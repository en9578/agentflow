package com.agentflow.core.annotation;

import java.lang.annotation.*;

@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Orchestrate {

    OrchestrationMode mode();

    String[] agents() default {};

    String orchestrator() default "";

    int maxIterations() default 10;

    long timeoutMillis() default 300_000;

    String description() default "";
}
