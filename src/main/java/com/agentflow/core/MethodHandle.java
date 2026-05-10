package com.agentflow.core;

@FunctionalInterface
public interface MethodHandle {
    String invoke(Object... args) throws Exception;
}
