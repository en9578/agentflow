package com.agentflow.core.annotation;

import java.lang.annotation.*;

@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface Param {

    String value();

    String description() default "";

    boolean required() default true;

    String defaultValue() default "";

    String[] enumValues() default {};
}
