package com.turbospork.agent

import android.app.Application
import com.turbospork.agent.data.api.KeystoreModelRouterStore
import com.turbospork.agent.data.api.ModelRouter
import com.turbospork.agent.data.security.KeystoreManager
import com.turbospork.agent.service.agent.AgentController
import com.turbospork.agent.service.media.ScreenCaptureManager

/**
 * Application container owning strictly on-device singletons.
 * Zero analytics, zero crash reporting SDKs, zero third-party telemetry.
 */
class SporkAgentApp : Application() {

    lateinit var keystoreManager: KeystoreManager
        private set

    lateinit var modelRouter: ModelRouter
        private set

    lateinit var screenCaptureManager: ScreenCaptureManager
        private set

    lateinit var agentController: AgentController
        private set

    override fun onCreate() {
        super.onCreate()
        keystoreManager = KeystoreManager(this)
        modelRouter = ModelRouter(KeystoreModelRouterStore(keystoreManager))
        screenCaptureManager = ScreenCaptureManager(this)
        agentController = AgentController(
            context = this,
            keystoreManager = keystoreManager,
            modelRouter = modelRouter,
            screenCaptureManager = screenCaptureManager
        )
    }
}
