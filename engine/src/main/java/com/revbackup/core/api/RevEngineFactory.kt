package com.revbackup.core.api

object RevEngineFactory {
    fun create(environment: EngineEnvironment): RevEngine =
        com.revbackup.core.engine.common.RevEngineImpl(environment)
}
