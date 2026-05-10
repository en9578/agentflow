package com.agentflow.core;

import java.util.Collection;

public enum ParameterType {
    STRING, NUMBER, BOOLEAN, OBJECT, ARRAY;

    public String toJsonType() {
        return switch (this) {
            case STRING -> "string";
            case NUMBER -> "number";
            case BOOLEAN -> "boolean";
            case OBJECT -> "object";
            case ARRAY -> "array";
        };
    }

    public static ParameterType fromJavaType(Class<?> clazz) {
        if (clazz == String.class) return STRING;
        if (Number.class.isAssignableFrom(clazz) ||
            clazz == int.class || clazz == long.class ||
            clazz == double.class || clazz == float.class) return NUMBER;
        if (clazz == boolean.class || clazz == Boolean.class) return BOOLEAN;
        if (clazz.isArray() || Collection.class.isAssignableFrom(clazz)) return ARRAY;
        return OBJECT;
    }
}