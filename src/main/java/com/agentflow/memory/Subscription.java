package com.agentflow.memory;

public record Subscription(String id, Blackboard blackboard) implements AutoCloseable {
    @Override
    public void close() {
        blackboard.unsubscribe(this);
    }
}
