package com.agentflow.core;

import com.agentflow.core.annotation.Param;
import com.agentflow.core.annotation.Tool;
import com.agentflow.core.annotation.ToolErrorStrategy;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.*;

public class ToolDefinition {

    private final String name;
    private final String description;
    private final List<ParameterDefinition> parameters;
    private final Method method;
    private final Object targetInstance;
    private final ToolErrorStrategy errorStrategy;
    private final long timeoutMillis;
    private final boolean requiresLLMProcessing;
    private final boolean isDynamic;
    private final String sourceProvider;
    private final MethodHandle methodHandle;

    public ToolDefinition(String name, String description, List<ParameterDefinition> parameters,
                          Method method, Object targetInstance, ToolErrorStrategy errorStrategy,
                          long timeoutMillis, boolean requiresLLMProcessing) {
        this(name, description, parameters, method, targetInstance, errorStrategy,
            timeoutMillis, requiresLLMProcessing, false, null, null);
    }

    public ToolDefinition(String name, String description, List<ParameterDefinition> parameters,
                          Method method, Object targetInstance, ToolErrorStrategy errorStrategy,
                          long timeoutMillis, boolean requiresLLMProcessing,
                          boolean isDynamic, String sourceProvider, MethodHandle methodHandle) {
        this.name = name;
        this.description = description;
        this.parameters = parameters != null ? List.copyOf(parameters) : List.of();
        this.method = method;
        this.targetInstance = targetInstance;
        this.errorStrategy = errorStrategy;
        this.timeoutMillis = timeoutMillis;
        this.requiresLLMProcessing = requiresLLMProcessing;
        this.isDynamic = isDynamic;
        this.sourceProvider = sourceProvider;
        this.methodHandle = methodHandle;
    }

    public static ToolDefinition fromMethod(Method method, Tool annotation, Object target) {
        String name = annotation.name().isEmpty() ? method.getName() : annotation.name();
        List<ParameterDefinition> params = new ArrayList<>();
        for (Parameter param : method.getParameters()) {
            Param paramAnnotation = param.getAnnotation(Param.class);
            if (paramAnnotation != null) {
                params.add(ParameterDefinition.fromAnnotation(paramAnnotation, param));
            }
        }
        return new ToolDefinition(name, annotation.description(), params, method, target,
            annotation.onError(), annotation.timeoutMillis(), annotation.requiresLLMProcessing());
    }

    public Map<String, Object> toFunctionSchema() {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name);
        function.put("description", description);

        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();

        for (ParameterDefinition p : this.parameters) {
            Map<String, Object> prop = new LinkedHashMap<>();
            prop.put("type", p.type().toJsonType());
            prop.put("description", p.description());
            properties.put(p.name(), prop);
            if (p.required()) required.add(p.name());
        }
        parameters.put("properties", properties);
        if (!required.isEmpty()) parameters.put("required", required);

        function.put("parameters", parameters);
        return function;
    }

    public String execute(Object... args) throws Exception {
        if (method != null) {
            method.setAccessible(true);
            Object result = method.invoke(targetInstance, args);
            if (result == null) return "Tool executed successfully (no return value)";
            if (result instanceof String s) return s;
            return result.toString();
        } else if (methodHandle != null) {
            return methodHandle.invoke(args);
        }
        throw new UnsupportedOperationException("No executable target for tool: " + name);
    }

    public String getName() { return name; }
    public String getDescription() { return description; }
    public List<ParameterDefinition> getParameters() { return parameters; }
    public Method getMethod() { return method; }
    public Object getTargetInstance() { return targetInstance; }
    public ToolErrorStrategy getErrorStrategy() { return errorStrategy; }
    public long getTimeoutMillis() { return timeoutMillis; }
    public boolean isRequiresLLMProcessing() { return requiresLLMProcessing; }
    public boolean isDynamic() { return isDynamic; }
    public String getSourceProvider() { return sourceProvider; }
    public MethodHandle getMethodHandle() { return methodHandle; }
}
