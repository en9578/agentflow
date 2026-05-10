package com.agentflow.core.annotation;

import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Agent {

    String name();

    String description() default "";

    ReasoningMode reasoningMode() default ReasoningMode.REACT;

    String model() default "";

    String[] tags() default {};

    AgentRole role() default AgentRole.WORKER;

    boolean enabled() default true;

    int order() default 0;

    int maxConcurrency() default Integer.MAX_VALUE;

    long timeoutMillis() default 0;
}
