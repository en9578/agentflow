package com.agentflow.core.annotation;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Tool {

    String name() default "";

    String description();

    ToolErrorStrategy onError() default ToolErrorStrategy.THROW;

    long timeoutMillis() default 30_000;

    boolean requiresLLMProcessing() default true;
}
