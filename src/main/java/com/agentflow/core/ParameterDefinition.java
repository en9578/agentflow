package com.agentflow.core;

import com.agentflow.core.annotation.Param;

import java.lang.reflect.Parameter;

public record ParameterDefinition(
    String name,
    String description,
    ParameterType type,
    boolean required,
    String defaultValue,
    String[] enumValues
) {
    public static ParameterDefinition fromAnnotation(Param annotation, Parameter param) {
        return new ParameterDefinition(
            annotation.value(),
            annotation.description(),
            ParameterType.fromJavaType(param.getType()),
            annotation.required(),
            annotation.defaultValue(),
            annotation.enumValues()
        );
    }
}
