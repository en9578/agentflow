package com.agentflow.core.registry;

import com.agentflow.core.Agent;
import com.agentflow.core.ToolDefinition;
import com.agentflow.core.exception.AgentDefinitionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.Aware;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;

@Component
public class AgentScanner implements BeanPostProcessor, ApplicationContextAware {

    private static final Logger log = LoggerFactory.getLogger(AgentScanner.class);

    private final AgentRegistry registry;
    private final ToolRegistry toolRegistry;
    private ApplicationContext applicationContext;

    public AgentScanner(AgentRegistry registry, ToolRegistry toolRegistry) {
        this.registry = registry;
        this.toolRegistry = toolRegistry;
    }

    @Override
    public void setApplicationContext(ApplicationContext ctx) {
        this.applicationContext = ctx;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        Class<?> clazz = org.springframework.aop.support.AopUtils.getTargetClass(bean);

        com.agentflow.core.annotation.Agent agentAnnotation = clazz.getAnnotation(com.agentflow.core.annotation.Agent.class);
        if (agentAnnotation != null && agentAnnotation.enabled()) {
            if (!(bean instanceof Agent)) {
                throw new AgentDefinitionException(
                    "@Agent class must implement Agent interface: " + clazz.getName());
            }
            registry.register((Agent) bean);
            registerTools((Agent) bean);
            log.info("Registered Agent: {} [{}]", agentAnnotation.name(), clazz.getSimpleName());
        }

        return bean;
    }

    private void registerTools(Agent agent) {
        for (ToolDefinition tool : agent.getTools()) {
            toolRegistry.register(agent.getMetadata().name(), tool);
        }
    }
}
