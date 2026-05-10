package com.agentflow.orchestration;

import com.agentflow.core.annotation.OrchestrationMode;

public interface Orchestrator {

    OrchestrationMode getMode();

    OrchestrationResult orchestrate(OrchestrationContext context);

    default void cancel() {
        throw new UnsupportedOperationException("Cancel not supported");
    }

    default OrchestrationStatus getStatus() {
        return OrchestrationStatus.IDLE;
    }
}
