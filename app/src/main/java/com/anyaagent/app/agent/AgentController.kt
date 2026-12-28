package com.anyaagent.app.agent

import android.content.Context
import android.os.SystemClock
import com.anyaagent.app.core.AnyaStatus
import com.anyaagent.app.core.AppState
import com.anyaagent.app.core.DebugDump
import com.anyaagent.app.core.RecipeStore
import com.anyaagent.app.core.Prefs
import com.anyaagent.app.data.TaskStore
import com.anyaagent.app.llm.LlmException
import com.anyaagent.app.llm.LlmImage
import com.anyaagent.app.llm.LlmReply
import com.anyaagent.app.llm.LlmTurn
import com.anyaagent.app.llm.ModelRouter
import com.anyaagent.app.service.ScreenAgentService
import com.anyaagent.app.voice.Speaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RunResult(
    val text: String,
    val pendingAction: AgentAction? = null,
    val steps: List<String> = emptyList(),
    val finished: Boolean = false,
    /** Action codes that actually ran, so a good task can be saved as a recipe. */
    val actions: List<String> = emptyList()
)

/**
 * The loop, in the order the brief asks for:
 *
 *  1. CommandRouter — fixed commands (alarm, volume, time, app kholo) model ke
 *     bina solve hote . Zero token.
 *  2. Cache — wahi command + wahi screen dobara aayi to action yaad hai. Zero token.
 *  3. Model — sirf jab upar wala confident na ho. Prompt ContextManager se aata
 *     hai (chhoti history, compressed tool output; instructions poore).
 *  4. Har step Room me save hota hai, isliye limit/crash ke baad wahin se resume.
 */
class AgentController(
    private val context: Context,
    private val router: ModelRouter,
    private val prefs: Prefs,
    private val speaker: Speaker?,
    private val taskStore: TaskStore
) {

    private val recipes = RecipeStore(context)

    /**
     * A new instruction given while a task is running. The loop folds it into the goal at
     * the next step; the task itself is never cancelled, so a stray background voice
     * cannot stop Anya's work.
     */
    @Volatile
    var pendingCorrection: String? = null

    /** The planner steps of the current task, so a good run can be saved as a recipe. */
    var lastPlan: List<String> = emptyList()

    /** Set when the next turn must see a complete, fresh screen. */
    private var forceFullUiDumpNextStep = false

    suspend fun run(
        task: String,
        carrySteps: List<String> = emptyList(),
        resumeWith: AgentAction? = null,
        alternatives: List<String> = emptyList()
    ): RunResult = try {
        runInner(task, carrySteps, resumeWith, alternatives)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // A crash inside the loop used to kill the whole process, which is what made
        // Android switch the accessibility service off with "app is malfunctioning".
        AppState.setStatus(AnyaStatus.IDLE, "")
        val where = e.stackTrace.take(3)
            .joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }
            .ifBlank { "unknown" }
        DebugDump.write(
            context,
            "crash in agent loop",
            "goal: $task\nexception: ${e.javaClass.name}: ${e.message}\nat: $where\n" +
                e.stackTrace.take(12).joinToString("\n") { "  ${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})" }
        )
        RunResult(
            "Something went wrong: ${e.javaClass.simpleName}: ${e.message ?: "unknown"} [$where]" +
                ". Say it again and I will retry.",
            null,
            carrySteps,
            finished = false
        )
    }

    /** Start time of the running task, for the one-line latency log. */
    private var taskStartedAt = 0L

    private suspend fun runInner(
        task: String,
        carrySteps: List<String> = emptyList(),
        resumeWith: AgentAction? = null,
        alternatives: List<String> = emptyList()
    ): RunResult {
        taskStartedAt = android.os.SystemClock.elapsedRealtime()
        val steps = carrySteps.toMutableList()
        var pending: AgentAction? = resumeWith
        var spentTokens = 0
        // Kaam ke saath bolna: the model's one-line "say" is spoken as the step starts.
        var lastNarrated = ""
        // look_at_screen tool: take a screenshot on the next step even if the text tree is fine.
        var forceVision = false

        AppState.setStatus(AnyaStatus.THINKING, "soch rahi hoon…")

        // 1. Router: jo command fixed hai uske liye model ko bhejna hi nahi.
        if (pending == null && steps.isEmpty()) {
            // "yaad rakho ki ...", "mujhe kya yaad hai?", "sab bhool jao": local memory
            // commands, no model call and no screen access.
            MemoryCommand.handle(task, prefs)?.let { reply ->
                speak(reply)
                taskStore.clear()
                return finish(reply, null, steps, finished = true)
            }
            // "torch on karo aur 7 baje ka alarm lagao": two local commands in one sentence.
            val parts = CommandRouter.splitCompound(task)
            if (parts.size > 1) {
                val routes = parts.map { CommandRouter.route(it) }
                val allLocal = routes.all {
                    it != null && it.confidence >= CommandRouter.THRESHOLD &&
                        it.intent !is com.anyaagent.app.agent.Intent.Chat
                }
                if (allLocal) {
                    val replies = mutableListOf<String>()
                    for (r in routes) {
                        DeviceActions.run(context, r!!.intent)?.let { replies += it }
                    }
                    if (replies.isNotEmpty()) {
                        val both = replies.joinToString(" ")
                        speak(both)
                        taskStore.clear()
                        return finish(both, null, steps, finished = true)
                    }
                }
            }
            // NLP front end: fillers hatao, spelling theek karo, phir router ko do.
            val route = CommandRouter.route(com.anyaagent.app.core.Nlu.normalize(task))
            if (route != null && route.confidence >= CommandRouter.THRESHOLD) {
                // A question ("aaj ka match kya hai") is answered by one Tavily search,
                // and the answer is kept for six hours so asking again costs nothing.
                if (route.intent is com.anyaagent.app.agent.Intent.ReadLink) {
                    val url = route.intent.url
                    val page = WebSearch.fetchPage(url)
                    if (!page.isNullOrBlank()) {
                        val summary = runCatching {
                            router.chat(
                                system = Prompts.withUserMemory(Prompts.LINK_READER, prefs.userNote),
                                turns = listOf(
                                    LlmTurn(
                                        fromUser = true,
                                        text = "LINK: $url\n\n" + WebSearch.fence("WEB_PAGE", page, 4000)
                                    )
                                ),
                                image = null
                            ).text.trim()
                        }.getOrNull().orEmpty()
                        if (summary.isNotBlank()) {
                            speak(summary)
                            taskStore.clear()
                            return finish(summary, null, steps, finished = true)
                        }
                    }
                }
                if (route.intent is com.anyaagent.app.agent.Intent.Chat) {
                    val canned = DeviceActions.run(context, route.intent)
                    val line = canned ?: runCatching {
                        router.chat(
                            system = Prompts.withUserMemory(Prompts.CHAT, prefs.userNote),
                            // Pichhli baatein bhi saath: "iska matlab kya hai" ka jawab mile.
                            turns = com.anyaagent.app.core.Conversation.turns() +
                                LlmTurn(fromUser = true, text = route.intent.text),
                            image = null
                        ).text.trim()
                    }.getOrNull().orEmpty()
                    // A greeting is always answered in words. It must never fall through to
                    // the screen agent, which would start opening apps and typing.
                    val reply = line.ifBlank { "Hello! What should I do?" }
                    speak(reply)
                    taskStore.clear()
                    return finish(reply, null, steps, finished = true)
                }
                if (route.intent is com.anyaagent.app.agent.Intent.AskInfo) {
                    var q = route.intent.query
                    // A long request has filler in it. One tiny call pulls out the words
                    // that should really be searched ("cricket match ka score aaj").
                    if (q.split(" ").size > 5) {
                        val squeezed = runCatching {
                            router.chat(
                                system = Prompts.QUERY_EXTRACTOR,
                                turns = listOf(
                                    LlmTurn(
                                        fromUser = true,
                                        text = "TODAY: " + java.text.SimpleDateFormat(
                                            "d MMMM yyyy, EEEE", java.util.Locale.ENGLISH
                                        ).format(java.util.Date()) + "\nREQUEST: $task"
                                    )
                                ),
                                image = null
                            ).text.trim()
                        }.getOrNull().orEmpty()
                        if (squeezed.length in 3..60) q = squeezed
                    }
                    val key = com.anyaagent.app.core.SecureStore(context).get("tavily").orEmpty()
                    val answer = WebSearch.answer(context, q, key)
                    if (answer != null) {
                        speak(answer)
                        taskStore.clear()
                        return finish(answer, null, steps, finished = true)
                    }
                    // No Tavily key or no answer: fall through to the normal loop.
                }
                if (route.intent is com.anyaagent.app.agent.Intent.Screenshot) {
                    val svc = ScreenAgentService.instance
                    val b64 = if (svc == null) null else withContext(Dispatchers.IO) { svc.screenshotBase64() }
                    val saved = b64?.let { DeviceActions.saveScreenshot(context, it) }
                    if (saved != null) {
                        speak(saved)
                        taskStore.clear()
                        return finish(saved, null, steps, finished = true)
                    }
                }
                val reply = DeviceActions.run(context, route.intent)
                if (reply != null) {
                    // "play <song>" — opening the results is only half the job: go on and
                    // tap the first video, no model call needed.
                    if (route.intent is com.anyaagent.app.agent.Intent.YouTubeSearch) {
                        steps += "YouTube search opened — tapping the first video"
                        delay(2800L)
                        val played = ScreenAgentService.instance?.playFirstVideo() == true
                        if (played) {
                            delay(1200L)
                            speak(reply)
                            taskStore.clear()
                            return finish("Playing the first result.", null, steps, finished = true)
                        }
                        // Nothing tappable yet: let the normal loop look at the screen.
                        delay(800L)
                    } else {
                        speak(reply)
                        taskStore.clear()
                        return finish(reply, null, steps, finished = true)
                    }
                }
            }
        }

        // A long sentence usually hides a 2-3 step task. One small call turns it into a
        // goal + checklist before any tapping starts, so the model cannot misread it.
        var planGoal = task
        var planList: List<String> = emptyList()
        // A short sentence that points at something on screen ("isame nahi", "neeche wala",
        // "ye nahi ye", "ruko mat karo") also needs the planner: the meaning is in the
        // reference, not in the number of words.
        val referenceWords = Regex(
            "\\b(isko|usko|iske|uske|isame|usme|isme|usme|ye|wo|yeh|woh|wala|wali|wale|" +
                "neeche|niche|upar|uper|up|down|pehla|pehle|doosra|dusra|teesra|aakhri|" +
                "ruko|ruko mat|mat karo|mat|nahi|ye nahi|wo nahi|kya kar|kya kiya|" +
                "hatao|hata|badlo|badal|wapas|wahi|yahi|same|this one|that one)\\b",
            RegexOption.IGNORE_CASE
        )
        val needsPlan = task.trim().split(Regex("\\s+")).size > 6 || referenceWords.containsMatchIn(task)
        val skill = com.anyaagent.app.core.Skills.match(context, task)
        if (skill != null) {
            // A user-written skill matched: its steps are the plan, no planner call.
            planGoal = skill.name
            planList = skill.steps
            steps += "plan (skill: ${skill.name})"
        } else {
        val savedRecipe = recipes.find(task)
        if (savedRecipe != null && savedRecipe.ok && savedRecipe.plan.isNotEmpty()) {
            // Same goal worked before: reuse its steps instead of spending a planner call.
            planGoal = savedRecipe.goal
            planList = savedRecipe.plan
            steps += "plan (saved): " + planList.joinToString(" | ")
        } else {
            val tpl = recipes.findTemplate(task)
            if (tpl != null) {
                // Same shape, new name/message: reuse the steps with the words swapped.
                planGoal = tpl.first.goal
                planList = tpl.second
                steps += "plan (template): " + planList.joinToString(" | ")
            }
        }
        }
        if (planList.isEmpty() && needsPlan) {
            val planned = runCatching {
                router.chat(
                    system = Prompts.PLANNER,
                    turns = listOf(LlmTurn(fromUser = true, text = "REQUEST: $task" + if (alternatives.size > 1) "\nALTERNATIVES: " + alternatives.joinToString(" | ") else "")),
                    image = null
                )
            }.getOrNull()
            val raw = planned?.text.orEmpty()
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            val json = if (start in 0 until end) raw.substring(start, end + 1) else ""
            if (json.isNotBlank()) {
                val obj = runCatching { org.json.JSONObject(json) }.getOrNull()
                if (obj == null) {
                    DebugDump.write(context, "planner parse failed", "task: $task\nreply:\n$raw")
                }
                val goalText = obj?.optString("goal").orEmpty().trim()
                if (goalText.isNotBlank()) planGoal = goalText
                val arr = obj?.optJSONArray("steps")
                if (arr != null) {
                    planList = (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } }.take(6)
                }
                if (planList.isNotEmpty()) steps += "plan: " + planList.joinToString(" | ")
            }
        }
        lastPlan = planList
        AppState.setProgress(
            if (planList.isNotEmpty()) AppState.Progress(planList.size, 0, planList.first()) else null
        )
        runActions.clear()
        var queuedActions: List<AgentAction> = emptyList()
        var failures = 0
        var asked = 0
        var openAppFailures = 0
        var lastAction = ""
        var repeat = 0
        val stepLimit = prefs.maxSteps.coerceIn(6, 200)
        val budget = prefs.taskTokenBudget
        val timeLimit = prefs.taskTimeLimitSeconds
        val deadline = if (timeLimit > 0) System.currentTimeMillis() + timeLimit * 1000L else Long.MAX_VALUE
        for (round in 0 until stepLimit) {
            // A call is ringing or going on: wait, do not cancel the task.
            while (com.anyaagent.app.core.CallGuard.active) delay(600L)
            // The user touched the screen: pause and say so, do not fight them.
            if (com.anyaagent.app.core.UserPause.take()) {
                runCatching { taskStore.save(planGoal, planList, steps) }
                return finish(
                    "Paused — you touched the screen. Say \"aage badho\" to continue from here.",
                    null, steps
                )
            }
            pendingCorrection?.let { c ->
                pendingCorrection = null
                if (c.isNotBlank()) {
                    planGoal = "$planGoal — user correction: $c"
                    steps += "user correction: $c"
                }
            }
            if (timeLimit > 0 && System.currentTimeMillis() > deadline) {
                return finish(
                    "Time limit (${prefs.taskTimeLimitSeconds} second) khatam. Kaam adhoora hai — \"aage badho\" say to wahin se shuru karungi.",
                    null, steps
                )
            }
            val service = ScreenAgentService.instance
                ?: return finish(
                    "Screen Control permission off hai. Settings me AnyaAgent ko accessibility me on karo.",
                    null, steps
                )

            // A spinner on screen means the UI is still being drawn: wait for it instead of
            // paying a model call to look at a half-built screen.
            var snapshot = service.snapshot()
            if (forceFullUiDumpNextStep) {
                // The screen moved under us: give the app a moment, then read it again.
                delay(250L)
                snapshot = service.snapshot()
                forceFullUiDumpNextStep = false
            }
            var busyWait = 0
            while (!snapshot.blocked && service.looksBusy() && busyWait < 40) {
                delay(300L)
                busyWait++
                snapshot = service.snapshot()
            }
            // App lock (pattern / PIN / fingerprint): ask the user, wait, then carry on.
            if (!snapshot.blocked && service.looksLocked()) {
                speak("This app is locked. Please unlock it — I will continue after that.")
                AppState.setCaption("Waiting for you to unlock the app…")
                var waited = 0
                while (waited < 90) {
                    delay(1000L)
                    waited++
                    snapshot = service.snapshot()
                    if (!service.looksLocked()) break
                }
                if (service.looksLocked()) {
                    return finish("The app is still locked. Unlock it, then say the task again.", null, steps)
                }
                steps += "app lock opened by the user — continuing"
                delay(600L)
                snapshot = service.snapshot()
            }
            // An ad or popup on top: close it and continue the same step, no model call.
            if (!snapshot.blocked) {
                val popup = service.popupCloseIndex()
                if (popup != null) {
                    service.tapNode(popup)
                    steps += "popup band kiya"
                    delay(600L)
                    snapshot = service.snapshot()
                }
            }
            if (snapshot.blocked) {
                return finish(snapshot.blockedReason ?: "Ye app blocked hai.", null, steps)
            }

            val beforeText = snapshot.asPrompt()
            val action: AgentAction
            if (pending != null) {
                action = pending
                pending = null
            } else if (queuedActions.isNotEmpty()) {
                action = queuedActions.first()
                queuedActions = queuedActions.drop(1)
                AppState.setCaption("planned step · 0 token")
            } else {
                // 2. Cache: isi goal + isi screen ka action pehle se pata hai?
                val cacheKey = ContextManager.cacheKey(planGoal, beforeText)
                val cached = runCatching { taskStore.cachedAction(cacheKey) }.getOrNull()
                val cachedAction = cached?.let { ActionParser.parse(it).action }

                if (cachedAction != null && !cachedAction.isTerminal() &&
                    isReplayable(cachedAction, snapshot)
                ) {
                    AppState.setCaption("yaad tha · 0 token")
                    action = cachedAction
                } else {
                    if (budget > 0 && spentTokens >= budget) {
                        return finish(
                            "The token budget for this task ($budget) ran out. Raise the budget in Settings, or say \"continue\" to carry on from here.",
                            null, steps
                        )
                    }
                    // Hybrid perception: text first, vision only as a fallback. A screenshot
                    // costs ~250-600 tokens, so it is attached only when the accessibility
                    // tree cannot describe the screen (canvas/game/WebView) or when the last
                    // taps did nothing.
                    val strict = prefs.strictPrivacy
                    val secretOnScreen = snapshot.nodes.any { it.sensitive }
                    val blockCapture = snapshot.blocked || (strict && secretOnScreen)
                    val actionable = snapshot.nodes.count { it.clickable || it.editable || it.scrollable }
                    val poorTree = actionable <= 3 || snapshot.nodes.isEmpty()
                    val needVision = poorTree || failures >= 1
                    // On-device OCR first: words off the pixels cost 0 vision tokens.
                    val ocr = if (poorTree && !blockCapture) {
                        withContext(Dispatchers.IO) { service.ocrText() }
                    } else {
                        null
                    }
                    val image = if (prefs.visionEnabled && !blockCapture && (needVision || forceVision) && ocr.isNullOrBlank()) {
                        withContext(Dispatchers.IO) {
                            service.screenshotBase64(
                                nodes = snapshot.nodes,
                                screenWidth = snapshot.screenWidth,
                                screenHeight = snapshot.screenHeight
                            )
                        }?.let(::LlmImage)
                    } else {
                        null
                    }
                    if (forceVision) {
                        forceVision = false
                        steps += "look_at_screen: screenshot attached"
                    }
                    // What happened last time this goal came up: the winning path, or the
                    // reason it failed. One short line, only when memory exists.
                    val memory = recipes.find(task)
                    val hint = when {
                        memory == null -> null
                        memory.ok && memory.actions.isNotEmpty() ->
                            "pehle ye chala: " + memory.actions.joinToString(" -> ")
                        memory.note.isNotBlank() -> "pichhli baar galat hua: " + memory.note
                        else -> null
                    }
                    if (failures >= 1) {
                        steps += "No visible change on the last step. Do not repeat that input — choose a different element or scroll"
                    }
                    val prompt = ContextManager.buildPrompt(
                        goal = planGoal,
                        plan = planList,
                        steps = steps,
                        screen = if (!ocr.isNullOrBlank()) "$beforeText\nOCR: ${ocr.take(600)}" else beforeText,
                        vision = image != null,
                        hint = hint,
                        userNote = prefs.userNote,
                        appsLine = com.anyaagent.app.core.AppCatalog.promptLine(context),
                        appTip = com.anyaagent.app.core.AppTips.tipFor(beforeText)
                    )
                    spentTokens += (Prompts.SYSTEM.length + prompt.length) / 4 + 40
                    AppState.setCaption("step ${round + 1} · ~${spentTokens} tokens")

                    val reply = try {
                        router.chat(
                            system = Prompts.SYSTEM,
                            // Har turn me pichhli baat: "wahi wala", "phir se", "iska matlab".
                            turns = com.anyaagent.app.core.Conversation.turns() +
                                LlmTurn(fromUser = true, text = prompt),
                            image = image,
                            onNote = { note -> AppState.setCaption(note) }
                        )
                    } catch (e: LlmException) {
                        DebugDump.write(
                            context,
                            "model error",
                            "goal: $task\nerror: ${e.message}\nprompt:\n$prompt\nscreen:\n$beforeText"
                        )
                        // Free tier limit hit? Answer from web search (Tavily key or the
                        // keyless fallback) instead of failing.
                        val searchFallback = runCatching {
                            val k = com.anyaagent.app.core.SecureStore(context).get("tavily").orEmpty()
                            WebSearch.answer(context, task, k)
                        }.getOrNull()
                        if (searchFallback != null) {
                            speak(searchFallback)
                            return finish(searchFallback, null, steps, finished = true)
                        }
                        return finish(e.message ?: "Model se baat nahi ho payi.", null, steps)
                    } catch (e: Exception) {
                        return finish("Something went wrong: ${e.message}", null, steps)
                    }
                    val step = ActionParser.parse(reply.text)
                    if (step.say.isNotBlank()) {
                        AppState.setCaption(step.say)
                        if (step.say != lastNarrated) {
                            lastNarrated = step.say
                            speak(step.say)
                        }
                    }
                    // "samajh nahi aaya" means the reply was not usable: keep the whole
                    // exchange on disk so the user can send it with one tap.
                    val unusable = step.action is AgentAction.Done &&
                        (step.action as AgentAction.Done).text.contains("samajh nahi", true)
                    if (unusable) {
                        DebugDump.write(
                            context,
                            "reply not understood",
                            "goal: $task\nraw reply:\n${reply.text}\nprompt sent:\n$prompt\nscreen:\n$beforeText"
                        )
                    }
                    val stepTokens = (Prompts.SYSTEM.length + prompt.length) / 4 + 40 +
                        reply.text.length / 4
                    spentTokens += reply.text.length / 4
                    recordUsage(reply.provider, stepTokens)
                    action = step.action
                    queuedActions = step.next
                    if (!unusable && !step.action.isTerminal() &&
                        reply.text.length <= 4000 && isReplayable(step.action, snapshot)
                    ) {
                        runCatching { taskStore.cacheAction(cacheKey, reply.text) }
                    }
                }
            }

            // Money is never sent by Anya, whatever the settings say. This runs before
            // any action — including zero-token sms/WhatsApp/call tools — can execute.
            val reason = action.permissionReason(snapshot)
            if (reason != null) {
                val refused = "Payment wala step main nahi karungi (${action.describe()}). Paisa aap khud bhejiye."
                speak(refused)
                return finish(refused, null, steps)
            }

            // A step that cannot be taken back needs the user's own sentence to justify it.
            // The check reads the task, never the model's JSON, so the model cannot approve
            // itself. A step the request never asked for is blocked, not questioned.
            val stepKind = com.anyaagent.app.core.Policy.kindOf(
                com.anyaagent.app.core.Policy.labelOf(action, snapshot)
            )
            if (stepKind != null && !com.anyaagent.app.core.Policy.askedFor(task, stepKind)) {
                val refused = "Ye step (${action.describe()}) aapne nahi maanga tha, isliye main ise nahi karungi."
                speak(refused)
                return finish(refused, null, steps)
            }
            if ((action is AgentAction.TypeText || action is AgentAction.TypeLabel) &&
                com.anyaagent.app.core.Policy.isDestructiveCommand(
                    when (action) {
                        is AgentAction.TypeText -> action.text
                        is AgentAction.TypeLabel -> action.text
                        else -> ""
                    }
                )
            ) {
                val refused = "Ye command delete ya control chheenta hai — aapke bina nahi chalaungi."
                speak(refused)
                return finish(refused, null, steps)
            }

            if (action is AgentAction.TypeText) {
                // Skytaps-style hard block: a secret field is never typed into, whatever
                // the settings say. The user fills passwords and OTPs themselves.
                val target = snapshot.nodes.getOrNull(action.index)
                if (target == null || target.sensitive ||
                    Redactor.looksSecret(target.text, action.text)
                ) {
                    return finish(
                        "Ye password/OTP jaisa field hai — wahan main type nahi karungi. Aap khud bhar do, phir say.",
                        null, steps
                    )
                }
            }
            if (action is AgentAction.TypeLabel) {
                val target = snapshot.nodes.firstOrNull { node ->
                    node.editable && node.text.lowercase().contains(action.label.trim().lowercase())
                }
                if ((target != null && target.sensitive) ||
                    Redactor.looksSecret(action.label, action.text) ||
                    Redactor.looksSecret("", action.text)
                ) {
                    return finish(
                        "Ye password/OTP jaisa field hai — wahan main type nahi karungi. Aap khud bhar do, phir say.",
                        null, steps
                    )
                }
            }

            if (action is AgentAction.Ask) {
                val question = action.question
                val hardStop = isHardBlocker(question)
                if (prefs.confirmBeforeSend || hardStop) {
                    speak(question)
                    return finish(question, null, steps)
                }
                steps += "you asked: ${question.take(50)} — user is busy, decide yourself"
                asked++
                if (asked >= 3) {
                    speak(question)
                    return finish(question, null, steps)
                }
                delay(250)
                continue
            }

            when (action) {
                is AgentAction.Done -> {
                    // Model ne done kaha — bas. Loop yahin band, state wapas IDLE.
                    speak(action.text)
                    taskStore.clear()
                    return finish(action.text, null, steps, finished = true)
                }
                is AgentAction.Stop -> {
                    val line = action.reason.ifBlank { "Ruk gayi." }
                    speak(line)
                    taskStore.clear()
                    return finish(line, null, steps)
                }
                // look_at_screen: next step gets a screenshot (and OCR if the tree is poor).
                AgentAction.LookAtScreen -> {
                    forceVision = true
                    steps += "look_at_screen: screenshot legi agle step par"
                    delay(300L)
                    continue
                }
                // web_search: internet par search kholo (Rox ka performSearch).
                is AgentAction.WebSearch -> {
                    val q = action.query.trim()
                    if (q.isBlank()) {
                        steps += "web_search: query khaali thi"
                    } else {
                        val reply = DeviceActions.run(context, com.anyaagent.app.agent.Intent.WebSearch(q))
                        steps += "web_search \"$q\" → ${reply ?: "fail"}"
                        if (reply != null) {
                            speak(reply)
                            taskStore.clear()
                            return finish(reply, null, steps, finished = true)
                        }
                    }
                    delay(200L)
                    continue
                }
                // wait_for_text: ruko jab tak text screen par na aa jaye (Rox ka screenWaitForText).
                is AgentAction.WaitForText -> {
                    val found = service.waitForText(action.text, action.timeoutMs.toLong())
                    steps += if (found) "wait_for_text \"${action.text}\" → mil gaya"
                    else "wait_for_text \"${action.text}\" → nahi aaya"
                    delay(150L)
                    continue
                }
                // scroll_to_text: scroll karte jao jab tak text na mile (Rox ka screenScrollToText).
                is AgentAction.ScrollToText -> {
                    val found = service.scrollToText(action.text, action.maxScrolls)
                    steps += if (found) "scroll_to_text \"${action.text}\" → mil gaya"
                    else "scroll_to_text \"${action.text}\" → nahi mila"
                    delay(150L)
                    continue
                }
                // getrox: hand the context back — conversation, last result list, remembered facts.
                AgentAction.GetContext -> {
                    val ctx = com.anyaagent.app.core.Conversation.contextBlock(
                        userNote = prefs.userNote
                    )
                    steps += "getrox: $ctx"
                    delay(200L)
                    continue
                }
                // Zero-token answers: read the screen, read SMS, send to a number.
                AgentAction.ReadScreen, is AgentAction.SmsRead, is AgentAction.WaRead,
                is AgentAction.WaReply, is AgentAction.Call -> {
                    val reply = DeviceActions.answer(context, action)
                    if (reply != null) {
                        speak(reply)
                        taskStore.clear()
                        return finish(reply, null, steps, finished = true)
                    }
                }
                // A number can be messaged directly. A NAME cannot: guessing a contact is
                // worse than doing the work, so open the app and keep the loop going.
                is AgentAction.WaSend -> {
                    com.anyaagent.app.core.AutoReply.noteUserReply(context)
                    // Number ho to seedha. Naam ho to contacts me dhoondo, phir wa.me link se
                    // chat khulti hai text prefilled ke saath aur send button khud dab jata hai —
                    // OpenDroid ka tareeka, bina WhatsApp me search karne ke.
                    var digits = action.to.filter { it.isDigit() }
                    if (digits.length < 10) {
                        digits = ContactResolver.resolve(context, action.to)?.let { ContactResolver.whatsappDigits(it) }.orEmpty()
                    }
                    if (digits.length >= 10) {
                        DeviceActions.answer(context, AgentAction.WaSend(digits, action.text))
                        // Waits for the chat, taps send, and checks the box is empty afterwards.
                        val sent = ScreenAgentService.instance?.sendWhatsApp() == true
                        val text = if (sent) "Message sent to ${action.to}."
                        else "WhatsApp chat is open — tap send, I could not verify it."
                        speak(text)
                        taskStore.clear()
                        return finish(text, null, steps, finished = true)
                    }
                    // Contact not found: WhatsApp khol ke aage ka loop chalao.
                    ScreenAgentService.instance?.openApp("whatsapp")
                    steps += "WhatsApp is open — search \"${action.to}\", open the chat, type \"${action.text}\", tap send"
                    delay(1800)
                    continue
                }
                is AgentAction.SmsSend -> {
                    if (action.to.any { it.isDigit() }) {
                        val reply = DeviceActions.answer(context, action)
                        if (reply != null) {
                            speak(reply)
                            taskStore.clear()
                            return finish(reply, null, steps, finished = true)
                        }
                    } else {
                        ScreenAgentService.instance?.openApp("messages")
                        steps += "SMS app is open — pick \"${action.to}\", type \"${action.text}\", tap send"
                        delay(1500)
                        continue
                    }
                }
                else -> Unit
            }

            AppState.setStatus(AnyaStatus.ACTING, action.describe())
            val ok = execute(service, action)
            action.code().takeIf { it.isNotBlank() }?.let { runActions.add(it) }
            if (ok && action is AgentAction.OpenApp) {
                val before = snapshot.packageName
                var waited = 0
                while (waited < 32) {
                    delay(250L)
                    waited++
                    val now = service.snapshot().packageName
                    if (now != before && now.isNotBlank()) break
                }
            }
            // Did the tap on a play button actually start something? A Pause control on
            // screen means yes; nothing means the video did not start.
            if (ok && (action is AgentAction.Tap || action is AgentAction.TapAt)) {
                delay(700L)
                if (service.isMediaPlaying()) steps += "media chal raha hai (Pause dikha)"
            }
            // The element was gone between the read and the tap: stop touching this screen and
            // let the next turn see the fresh one (OpenPhoneUse's STOPPED rule).
            if (!ok) {
                queuedActions = emptyList()
                if (action is AgentAction.Tap || action is AgentAction.TapAt) {
                    forceFullUiDumpNextStep = true
                }
            }
            val label = action.describe()
            if (label == lastAction) {
                repeat++
                if (repeat >= 2) {
                    steps += "you have done \"$label\" $repeat times and the screen is not moving on — choose a different element, scroll, or go back"
                }
            } else {
                repeat = 0
                lastAction = label
            }

            // Rox ka tareeka: har action ke baad screen dobara padho aur verify karo —
            // screen badla ya nahi. Yahi result model ko wapas jaata hai.
            var changed = true
            if (ok) {
                delay(if (action is AgentAction.Tap || action is AgentAction.TapAt) 450L else 150L)
                val after = runCatching { service.snapshot().asPrompt() }.getOrDefault(beforeText)
                changed = after != beforeText
            }
            steps += when {
                !ok -> "$label → fail (id screen par nahi mila — screen dobara padho)"
                !changed -> "$label → no visible change. Do not repeat this input — pick another element or scroll"
                else -> "$label → ok"
            }
            failures = if (ok && changed) 0 else failures + 1

            // "vidmate kholo" jab app hi na ho: 5 failures ka intezaar karne ki jagah
            // seedha batao, taaki quota barbaad na ho.
            if (action is AgentAction.OpenApp && !ok) {
                openAppFailures++
                if (openAppFailures >= 2) {
                    return finish(
                        "\"${action.name}\" is phone me  not found. Naam theek say, ya Play Store se install karke say.",
                        null, steps
                    )
                }
            }

            // 4. Checkpoint: har step disk par, taaki resume ho sake.
            runCatching { taskStore.save(planGoal, planList, steps) }

            if (failures >= 2) {
                // A cheap second opinion: one small question instead of another full step.
                val doneNow = runCatching {
                    router.chat(
                        system = Prompts.DECISION,
                        turns = listOf(
                            LlmTurn(
                                fromUser = true,
                                text = "GOAL: $task\nSCREEN:\n" + snapshot.asPrompt().take(1200)
                            )
                        ),
                        image = null
                    ).text.trim().uppercase().startsWith("YES")
                }.getOrDefault(false)
                if (doneNow) {
                    val text = "Ho gaya — screen par goal poora dikh raha hai."
                    speak(text)
                    taskStore.clear()
                    return finish(text, null, steps, finished = true)
                }
            }
            if (failures >= 3) {
                steps += "note: last $failures actions failed, pick a different element"
            }
            if (failures >= 5) {
                return finish(
                    "Yahan se aage nahi ja pa rahi — screen par jo chahiye wo mil nahi raha. Tum ek baar dekh ke batao kya karna hai?",
                    null, steps
                )
            }
            // Event-driven settle: wait until the screen stops changing instead of
            // sleeping a fixed time on every step.
            val settleStart = SystemClock.elapsedRealtime()
            service.awaitSettled(
                sinceMs = settleStart,
                quietMs = 200L,
                timeoutMs = settleDelay(action)
            )
        }

        return finish(
            buildString {
                append("Main $stepLimit step tak gayi par kaam poora nahi hua. ")
                val tail = steps.takeLast(6)
                if (tail.isNotEmpty()) {
                    append("Aakhri steps: ")
                    append(tail.joinToString("; "))
                    append(". ")
                }
                append("\"aage badho\" say to wahin se shuru karungi.")
            },
            null, steps
        )
    }

    private suspend fun execute(service: ScreenAgentService, action: AgentAction): Boolean =
        when (action) {
            is AgentAction.Tap -> service.tapNode(action.index)
            is AgentAction.TapAt -> service.tapPoint(action.x, action.y)
            is AgentAction.LongPress -> service.longPressNode(action.index)
            is AgentAction.TypeText -> withContext(Dispatchers.Default) {
                // typeInto() sleeps briefly when it has to tap the field first; keep that
                // off the main thread so the overlay never stutters or ANRs.
                service.typeInto(action.index, action.text)
            }
            is AgentAction.Swipe -> service.swipe(action.direction)
            is AgentAction.Scroll -> service.scroll(action.direction)
            AgentAction.Back -> service.pressBack()
            AgentAction.Home -> service.pressHome()
            AgentAction.Recents -> service.pressRecents()
            AgentAction.Enter -> service.pressEnter()
            is AgentAction.TapLabel -> service.tapLabel(action.label)
            is AgentAction.TypeLabel -> withContext(Dispatchers.Default) {
                service.typeLabel(action.label, action.text)
            }
            is AgentAction.OpenApp -> service.openApp(action.name)
            is AgentAction.OpenUrl -> service.openUrl(action.url)
            is AgentAction.Wait -> {
                delay(action.ms.toLong())
                true
            }
            else -> false
        }

    private fun settleDelay(action: AgentAction): Long = when (action) {
        is AgentAction.OpenApp, is AgentAction.OpenUrl -> 1800
        is AgentAction.Tap, is AgentAction.TapAt, is AgentAction.LongPress -> 900
        is AgentAction.TypeText -> 600
        is AgentAction.Swipe, is AgentAction.Scroll -> 700
        AgentAction.Back, AgentAction.Home, AgentAction.Recents -> 900
        else -> 500
    }

    /** Only navigation/benign taps are cached; never send/pay/type actions. */
    private fun isReplayable(action: AgentAction, snapshot: ScreenSnapshot): Boolean {
        if (action.isTerminal()) return false
        return when (action) {
            is AgentAction.OpenApp, is AgentAction.Scroll, is AgentAction.Swipe,
            AgentAction.Back, AgentAction.Home, AgentAction.Recents, is AgentAction.Wait -> true
            is AgentAction.Tap -> {
                val node = snapshot.nodes.getOrNull(action.index) ?: return false
                !node.sensitive &&
                    com.anyaagent.app.core.Policy.kindOf(node.text) == null &&
                    action.permissionReason(snapshot) == null
            }
            is AgentAction.LongPress -> {
                val node = snapshot.nodes.getOrNull(action.index) ?: return false
                !node.sensitive &&
                    com.anyaagent.app.core.Policy.kindOf(node.text) == null &&
                    action.permissionReason(snapshot) == null
            }
            is AgentAction.TapLabel ->
                com.anyaagent.app.core.Policy.kindOf(action.label) == null &&
                    action.permissionReason(snapshot) == null
            else -> false
        }
    }

    private fun recordUsage(provider: String, tokens: Int) {
        if (provider.isBlank() || tokens <= 0) return
        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        runCatching { prefs.addTokenUsage(provider, day, tokens) }
    }

    private fun speak(text: String) {
        if (!prefs.speakReplies || text.isBlank()) return
        AppState.setStatus(AnyaStatus.SPEAKING, text)
        speaker?.speak(text)
    }

    private val runActions = mutableListOf<String>()

    private fun finish(
        text: String,
        pending: AgentAction?,
        steps: List<String>,
        finished: Boolean = false
    ): RunResult {
        AppState.setStatus(AnyaStatus.IDLE, "")
        AppState.setProgress(null)
        if (taskStartedAt > 0L) {
            val ms = android.os.SystemClock.elapsedRealtime() - taskStartedAt
            // One line per task: how long it took and how many steps it cost.
            android.util.Log.d("AnyaAgent", "task finished: ${steps.size} steps, $ms ms, done=$finished")
            taskStartedAt = 0L
        }
        return RunResult(text, pending, steps, finished, runActions.toList())
    }

    /** Questions Anya must always ask: she cannot guess a secret or make a bank login. */
    private fun isHardBlocker(question: String): Boolean {
        if (com.anyaagent.app.agent.Redactor.looksSecret(question, "")) return true
        return Regex("\\b(login|log in|sign in|sign up|bank|banking|payment|upi)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(question)
    }

}
