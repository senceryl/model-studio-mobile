package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.engine.Attempt
import com.modelstudio.mobile.engine.TurnEngine

internal class TurnRegistry : TurnEngine<ActiveProvider, TurnRegistry.Turn>(::Turn) {
    class Turn(provider: ActiveProvider, session: String?) : Attempt<ActiveProvider>(provider, session) {
        var finishing = false
        var cli: com.modelstudio.mobile.runtime.CliRun? = null
        var completion: kotlinx.coroutines.CompletableDeferred<String>? = null
    }
    fun begin(workspace: String, provider: ActiveProvider = ActiveProvider.AGY) = begin(workspace, provider, null)
    fun accepts(ws: String, session: String?, key: String?) = accepts(ws, ActiveProvider.AGY, session, key)
}
