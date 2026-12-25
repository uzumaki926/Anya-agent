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
import com.anyaagent.app.llm.LlmTurn
import com.anyaagent.app.llm.ModelRouter
import com.anyaagent.app.service.ScreenAgentService
import com.anyaagent.app.voice.Speaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class RunResult(
    val text: String,
    val pendingAction: AgentAction? = null,
    val steps: List<String> = emptyList(),
    val finished: Boolean = false,
    val actions: List<String> = emptyList()
)

class AgentController(
    private val context: Context,
    private val router: ModelRouter,
    private val prefs: Prefs,
    private val speaker: Speaker?,
    private val taskStore: TaskStore
) {

    private val recipes = RecipeStore(context)

    @Volatile
    var pendingCorrection: String? = null

    var lastPlan: List<String> = emptyList()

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

    private suspend fun runInner(
        task: String,
        carrySteps: List<String> = emptyList(),
        resumeWith: AgentAction? = null,
        alternatives: List<String> = emptyList()
    ): RunResult {
        val steps = carrySteps.toMutableList()
        var pending: AgentAction? = resumeWith
        var spentTokens = 0

        AppState.setStatus(AnyaStatus.THINKING, "soch rahi hoon…")

        if (pending == null && steps.isEmpty()) {
            val route = CommandRouter.route(task)
            if (route != null && route.confidence >= CommandRouter.THRESHOLD) {
                if (route.intent is com.anyaagent.app.agent.Intent.AskInfo) {
                    var q = route.intent.query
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
                    val cached = WebSearch.cached(context, q)
                    val answer = cached ?: if (key.isBlank()) null else WebSearch.tavily(context, key, q)
                    if (answer != null) {
                        if (cached == null) WebSearch.put(context, q, answer)
                        speak(answer)
                        taskStore.clear()
                        return finish(answer, null, steps, finished = true)
                    }
                }
                val reply = DeviceActions.run(context, route.intent)
                if (reply != null) {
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
                        delay(800L)
                    } else {
                        speak(reply)
                        taskStore.clear()
                        return finish(reply, null, steps, finished = true)
                    }
                }
            }
        }

        var planGoal = task
        var planList: List<String> = emptyList()
        val referenceWords = Regex(
            "\\b(isko|usko|iske|uske|isame|usme|isme|usme|ye|wo|yeh|woh|wala|wali|wale|" +
                "neeche|niche|upar|uper|up|down|pehla|pehle|doosra|dusra|teesra|aakhri|" +
                "ruko|ruko mat|mat karo|mat|nahi|ye nahi|wo nahi|kya kar|kya kiya|" +
                "hatao|hata|badlo|badal|wapas|wahi|yahi|same|this one|that one)\\b",
            RegexOption.IGNORE_CASE
        )
        val needsPlan = task.trim().split(Regex("\\s+")).size > 6 || referenceWords.containsMatchIn(task)
        val savedRecipe = recipes.find(task)
        if (savedRecipe != null && savedRecipe.ok && savedRecipe.plan.isNotEmpty()) {
            planGoal = savedRecipe.goal
            planList = savedRecipe.plan
            steps += "plan (saved): " + planList.joinToString(" | ")
        } else {
            val tpl = recipes.findTemplate(task)
            if (tpl != null) {
                planGoal = tpl.first.goal
                planList = tpl.second
                steps += "plan (template): " + planList.joinToString(" | ")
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
        runActions.clear()
        var failures = 0
        var asked = 0
        var openAppFailures = 0
        var openAppJustRan = false
        var openAppNudgeUsed = false
        var lastAction = ""
        var repeat = 0
        val stepLimit = prefs.maxSteps.coerceIn(6, 200)
        val budget = prefs.taskTokenBudget
        val timeLimit = prefs.taskTimeLimitSeconds
        val deadline = if (timeLimit > 0) System.currentTimeMillis() + timeLimit * 1000L else Long.MAX_VALUE
        val queue = ArrayDeque<AgentAction>()
        var planDone = 0

        for (round in 0 until stepLimit) {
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

            var snapshot = service.snapshot()
            if (forceFullUiDumpNextStep) {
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
            var fromPlan = false
            if (pending != null) {
                action = pending
                pending = null
            } else if (queue.isNotEmpty()) {
                action = queue.removeFirst()
                fromPlan = true
                AppState.setCaption("plan · 0 token")
            } else {
                val cacheKey = ContextManager.cacheKey(task, beforeText)
                val cached = runCatching { taskStore.cachedAction(cacheKey) }.getOrNull()
                val cachedAction = cached?.let { ActionParser.parse(it).action }

                if (cachedAction != null && !cachedAction.isTerminal()) {
                    AppState.setCaption("yaad tha · 0 token")
                    action = cachedAction
                } else {
                    if (budget > 0 && spentTokens >= budget) {
                        return finish(
                            "The token budget for this task ($budget) ran out. Raise the budget in Settings, or say \"continue\" to carry on from here.",
                            null, steps
                        )
                    }
                    val strict = prefs.strictPrivacy
                    val secretOnScreen = snapshot.nodes.any { it.sensitive }
                    val blockCapture = strict && (secretOnScreen || snapshot.blocked)
                    val actionable = snapshot.nodes.count { it.clickable || it.editable || it.scrollable }
                    val poorTree = actionable <= 3 || snapshot.nodes.isEmpty()
                    val needVision = poorTree || failures >= 1
                    val ocr = if (poorTree && !blockCapture) {
                        withContext(Dispatchers.IO) { service.ocrText() }
                    } else {
                        null
                    }
                    val image = if (prefs.visionEnabled && !blockCapture && needVision && ocr.isNullOrBlank()) {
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
                    val memory = recipes.find(task)
                    val hint = when {
                        memory == null -> null
                        memory.ok && memory.actions.isNotEmpty() ->
                            "pehle ye chala: " + memory.actions.joinToString(" -> ")
                        memory.note.isNotBlank() -> "pichhli baar galat hua: " + memory.note
                        else -> null
                    }
                    if (failures >= 1) {
                        steps += "Reflect before acting: the last attempt did not change the screen — choose a different element or scroll"
                    }
                    val prompt = ContextManager.buildPrompt(
                        goal = planGoal,
                        plan = planList.mapIndexed { i, s -> if (i < planDone) "✓ $s" else s },
                        steps = steps,
                        screen = if (!ocr.isNullOrBlank()) "$beforeText\nOCR: ${ocr.take(600)}" else beforeText,
                        vision = image != null,
                        hint = hint,
                        userNote = prefs.userNote
                    )
                    spentTokens += (Prompts.SYSTEM.length + prompt.length) / 4 + 40
                    AppState.setCaption("step ${round + 1} · ~${spentTokens} tokens")

                    val reply = try {
                        router.chat(
                            system = Prompts.SYSTEM,
                            turns = listOf(LlmTurn(fromUser = true, text = prompt)),
                            image = image,
                            onNote = { note -> AppState.setCaption(note) }
                        )
                    } catch (e: LlmException) {
                        DebugDump.write(
                            context,
                            "model error",
                            "goal: $task\nerror: ${e.message}\nprompt:\n$prompt\nscreen:\n$beforeText"
                        )
                        val tavilyFallback = runCatching {
                            val k = com.anyaagent.app.core.SecureStore(context).get("tavily").orEmpty()
                            if (k.isBlank()) null else WebSearch.tavily(context, k, task)
                        }.getOrNull()
                        if (tavilyFallback != null) {
                            WebSearch.put(context, task, tavilyFallback)
                            speak(tavilyFallback)
                            return finish(tavilyFallback, null, steps, finished = true)
                        }
                        return finish(e.message ?: "Model se baat nahi ho payi.", null, steps)
                    } catch (e: Exception) {
                        return finish("Something went wrong: ${e.message}", null, steps)
                    }
                    val step = ActionParser.parse(reply.text)
                    if (step.say.isNotBlank()) AppState.setCaption(step.say)
                    val unusable = step.action is AgentAction.Done &&
                        (step.action as AgentAction.Done).text.contains("samajh nahi", true)
                    if (unusable) {
                        DebugDump.write(
                            context,
                            "reply not understood",
                            "goal: $task\nraw reply:\n${reply.text}\nprompt sent:\n$prompt\nscreen:\n$beforeText"
                        )
                    }
                    spentTokens += reply.text.length / 4
                    queue.clear()
                    if (step.next.isNotEmpty()) queue.addAll(step.next)
                    action = step.action
                    if (!unusable && !step.action.isTerminal()) {
                        runCatching { taskStore.cacheAction(cacheKey, reply.text) }
                    }
                }
            }

            if (action is AgentAction.Ask) {
                val question = action.question
                val hardStop = HARD_BLOCKERS.any { question.lowercase().contains(it) }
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
                    val moreToDo = task.trim().split(" ").size > 3 ||
                        task.contains(" aur ", true) || task.contains(" and ", true)
                    if (runActions.isEmpty() && moreToDo && !openAppNudgeUsed) {
                        openAppNudgeUsed = true
                        steps += "abhi kuch kiya hi nahi — kaam shuru karo, done mat say"
                        delay(400L)
                        continue
                    }
                    if (queue.isNotEmpty()) {
                        steps += "plan ke steps bache hain — pehle unhe poora karo"
                        delay(250L)
                        continue
                    }
                    if (openAppJustRan && moreToDo && !openAppNudgeUsed) {
                        openAppNudgeUsed = true
                        openAppJustRan = false
                        steps += "app khul gaya — ab andar ka kaam karo (type/click), done mat say"
                        delay(900L)
                        continue
                    }
                    speak(action.text)
                    taskStore.clear()
                    return finish(action.text, null, steps, finished = true)
                }
                is AgentAction.Stop -> {
                    taskStore.clear()
                    return finish(action.reason.ifBlank { "Ruk gayi." }, null, steps)
                }
                AgentAction.ReadScreen, is AgentAction.SmsRead, is AgentAction.WaRead,
                is AgentAction.WaReply, is AgentAction.Call -> {
                    val reply = DeviceActions.answer(context, action)
                    if (reply != null) {
                        speak(reply)
                        taskStore.clear()
                        return finish(reply, null, steps, finished = true)
                    }
                }
                is AgentAction.WaSend -> {
                    var digits = action.to.filter { it.isDigit() }
                    if (digits.length < 10) {
                        digits = ContactResolver.resolve(context, action.to)?.let { ContactResolver.whatsappDigits(it) }.orEmpty()
                    }
                    if (digits.length >= 10) {
                        DeviceActions.answer(context, AgentAction.WaSend(digits, action.text))
                        val sent = ScreenAgentService.instance?.sendWhatsApp() == true
                        val text = if (sent) "Message sent to ${action.to}."
                        else "WhatsApp chat is open — tap send, I could not verify it."
                        speak(text)
                        taskStore.clear()
                        return finish(text, null, steps, finished = true)
                    }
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

            if (prefs.confirmBeforeSend) {
                val reason = action.permissionReason(snapshot)
                if (reason != null) {
                    val question = "Agla step $reason ke liye hai (${action.describe()}). Kar doon? 'haan' say."
                    speak(question)
                    return finish(question, action, steps)
                }
            }

            if (action is AgentAction.TypeText) {
                val target = snapshot.nodes.getOrNull(action.index)
                if (target == null || target.sensitive ||
                    Redactor.looksSecret(target.text, action.text.orEmpty())
                ) {
                    return finish(
                        "Ye password/OTP jaisa field hai — wahan main type nahi karungi. Aap khud bhar do, phir say.",
                        null, steps
                    )
                }
            }

            AppState.setStatus(AnyaStatus.ACTING, action.describe())
            val ok = execute(service, action)
            action.code().takeIf { it.isNotBlank() }?.let { runActions.add(it) }
            openAppJustRan = action is AgentAction.OpenApp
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
            if (ok && (action is AgentAction.Tap || action is AgentAction.TapAt)) {
                delay(700L)
                if (service.isMediaPlaying()) steps += "media chal raha hai (Pause dikha)"
            }
            if (!ok && (action is AgentAction.Tap || action is AgentAction.TapAt)) {
                forceFullUiDumpNextStep = true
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

            var changed = true
            if (ok && (action is AgentAction.Tap || action is AgentAction.TapAt)) {
                delay(450)
                val after = runCatching { service.snapshot().asPrompt() }.getOrDefault(beforeText)
                changed = after != beforeText
            }
            steps += when {
                !ok -> "$label → fail"
                !changed -> "$label → tap went through but the screen did not change"
                else -> "$label → ok"
            }
            failures = if (ok && changed) 0 else failures + 1
            if (ok && planDone < planList.size) planDone++

            if (action is AgentAction.OpenApp && !ok) {
                openAppFailures++
                if (openAppFailures >= 2) {
                    return finish(
                        "\"${action.name}\" is phone me  not found. Naam theek say, ya Play Store se install karke say.",
                        null, steps
                    )
                }
            }

            if (fromPlan && (!ok || changed) && queue.isNotEmpty()) {
                val next = queue.first()
                val labelBased = next is AgentAction.TapLabel || next is AgentAction.TypeLabel
                if (!labelBased) queue.clear()
                steps += "plan cancelled — screen moved on, indices changed"
            }

            runCatching { taskStore.save(task, emptyList(), steps) }

            if (failures >= 3) {
                steps += "note: last $failures actions failed, pick a different element"
            }
            if (failures >= 5) {
                return finish(
                    "Yahan se aage nahi ja pa rahi — screen par jo chahiye wo mil nahi raha. Tum ek baar dekh ke batao kya karna hai?",
                    null, steps
                )
            }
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
        return RunResult(text, pending, steps, finished, runActions.toList())
    }

    companion object {
        private val HARD_BLOCKERS = listOf(
            "password", "otp", "pin", "verification code", "login", "bank", "card number"
        )
    }
}
