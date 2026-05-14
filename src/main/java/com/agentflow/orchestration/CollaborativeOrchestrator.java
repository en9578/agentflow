package com.agentflow.orchestration;

import com.agentflow.core.Agent;
import com.agentflow.core.annotation.OrchestrationMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.memory.Blackboard;
import com.agentflow.orchestration.OrchestrationResult.AgentExecutionRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

public class CollaborativeOrchestrator implements Orchestrator {

    private static final Logger log = LoggerFactory.getLogger(CollaborativeOrchestrator.class);

    private final List<Agent> participants;
    private Blackboard blackboard;
    private final int maxRounds;
    private final long agentTimeoutMs;
    private int currentRound = 0;

    public CollaborativeOrchestrator(List<Agent> participants, int maxRounds, long agentTimeoutMs) {
        this.participants = participants;
        this.maxRounds = maxRounds;
        this.agentTimeoutMs = agentTimeoutMs;
    }

    @Override
    public OrchestrationMode getMode() { return OrchestrationMode.COLLABORATIVE; }

    @Override
    public OrchestrationResult orchestrate(OrchestrationContext context) {
        this.blackboard = context.getBlackboard();
        String topic = context.getInitialMessage().getContent();

        log.info("Starting collaborative discussion: {} participants, max {} rounds, agent timeout {}ms",
            participants.size(), maxRounds, agentTimeoutMs);
        for (Agent p : participants) {
            log.info("  Participant: {} ({})", p.getMetadata().name(), p.getMetadata().description());
        }

        if (blackboard != null) {
            blackboard.clear();
            blackboard.post(Message.system("Discussion topic: " + topic));
        }

        List<DiscussionTurn> transcript = new ArrayList<>();
        List<AgentExecutionRecord> records = new ArrayList<>();
        currentRound = 0;
        long overallStart = System.currentTimeMillis();

        postOpeningStatement(topic);

        for (currentRound = 0; currentRound < maxRounds; currentRound++) {
            long roundStart = System.currentTimeMillis();
            context.checkCancelled();

            log.info("=== Collaborative Round {}/{} starting ({} participants) ===",
                currentRound + 1, maxRounds, participants.size());

            boolean roundHasNewContent = executeRound(context, transcript, records, topic);

            long roundDuration = System.currentTimeMillis() - roundStart;
            log.info("=== Round {}/{} completed in {}ms ===",
                currentRound + 1, maxRounds, roundDuration);

            if (!roundHasNewContent) {
                log.info("No new content in round {}, ending discussion", currentRound + 1);
                break;
            }

            if (detectConsensus(transcript)) {
                log.info("Discussion reached consensus at round {}", currentRound + 1);
                break;
            }

            if (detectMajorityFinalPosition(transcript)) {
                log.info("Majority declared final position at round {}", currentRound + 1);
                break;
            }

            long elapsed = System.currentTimeMillis() - overallStart;
            long estimatedRemaining = roundDuration > 0
                ? (maxRounds - currentRound - 1) * roundDuration
                : 0;
            log.info("Elapsed: {}ms, est. remaining: {}ms ({} rounds remain)",
                elapsed, estimatedRemaining, maxRounds - currentRound - 1);
        }

        long totalDuration = System.currentTimeMillis() - overallStart;
        String finalSummary = buildFinalSummary(transcript, topic);
        records.add(new AgentExecutionRecord(
            "SYNTHESIZER", com.agentflow.core.annotation.AgentRole.WORKER, maxRounds,
            Message.user(topic),
            AgentResponse.finalAnswer(finalSummary, TokenUsage.empty()),
            totalDuration, Instant.now(), Instant.now()
        ));

        log.info("Collaborative discussion finished in {}ms, {} rounds, {} turns",
            totalDuration, currentRound, transcript.size());

        return OrchestrationResult.completed(context.getOrchestrationId(),
            records, aggregateTokenUsage(records), finalSummary);
    }

    private void postOpeningStatement(String topic) {
        if (blackboard != null) {
            blackboard.post(Message.system(String.format(
                "=== Round 1 Begins ===\n" +
                "Participants: %s\n" +
                "Each participant will now share their opening analysis.\n" +
                "After all opening statements, Round 2 will allow direct responses to others' points.",
                participants.stream().map(a -> a.getMetadata().name()).collect(Collectors.joining(", "))
            )));
        }
    }

    private boolean executeRound(OrchestrationContext context,
                                  List<DiscussionTurn> transcript,
                                  List<AgentExecutionRecord> records,
                                  String topic) {
        boolean hasNewContent = false;

        for (int turnIdx = 0; turnIdx < participants.size(); turnIdx++) {
            context.checkCancelled();
            Agent agent = participants.get(turnIdx);

            AgentContext agentCtx = context.getAgentContext(agent.getMetadata().name());
            String speakerPrompt = buildCollaborativePrompt(agent, transcript, topic);

            log.info("  [Round {}/{}, Turn {}/{}] {} starting...",
                currentRound + 1, maxRounds, turnIdx + 1, participants.size(),
                agent.getMetadata().name());

            long startMs = System.currentTimeMillis();
            AgentResponse response;
            try {
                response = agent.receive(agentCtx, Message.user(speakerPrompt));
            } catch (Exception e) {
                log.error("Agent {} failed: {}", agent.getMetadata().name(), e.getMessage());
                response = AgentResponse.error("[" + agent.getMetadata().name() + "] Error: " + e.getMessage());
            }
            long durationMs = System.currentTimeMillis() - startMs;

            log.info("  [Round {}/{}, Turn {}/{}] {} finished in {}ms ({} chars)",
                currentRound + 1, maxRounds, turnIdx + 1, participants.size(),
                agent.getMetadata().name(), durationMs,
                response.getContent() != null ? response.getContent().length() : 0);

            if (durationMs > agentTimeoutMs) {
                log.warn("  Agent {} took {}ms, exceeding timeout of {}ms",
                    agent.getMetadata().name(), durationMs, agentTimeoutMs);
            }

            DiscussionTurn turn = new DiscussionTurn(
                currentRound, turnIdx,
                agent.getMetadata().name(),
                agent.getMetadata().description(),
                agent.getMetadata().role(),
                response.getContent() != null ? response.getContent() : "No response"
            );
            transcript.add(turn);
            hasNewContent = true;

            postToBlackboard(agent, response, turn);

            records.add(new AgentExecutionRecord(
                agent.getMetadata().name(), agent.getMetadata().role(), currentRound,
                Message.user(speakerPrompt), response, durationMs, Instant.now(),
                Instant.now()
            ));

            postRoundTransitionMarker(agent, turnIdx);

            if (response.isCollaborationFinished()) {
                log.info("{} explicitly declared FINAL POSITION in round {}",
                    agent.getMetadata().name(), currentRound + 1);
            }
        }

        return hasNewContent;
    }

    private void postToBlackboard(Agent agent, AgentResponse response, DiscussionTurn turn) {
        if (blackboard == null) return;
        Map<String, Object> meta = new HashMap<>();
        meta.put("speaker", agent.getMetadata().name());
        meta.put("round", currentRound);
        meta.put("turnIndex", turn.turnIndex);
        meta.put("role", agent.getMetadata().role().name());
        meta.put("isFinalPosition", response.isCollaborationFinished());
        Message record = new Message(
            UUID.randomUUID().toString(), Message.Role.ASSISTANT,
            response.getContent(),
            Collections.unmodifiableMap(meta),
            Instant.now(), null, null
        );
        blackboard.post(record);
    }

    private void postRoundTransitionMarker(Agent agent, int turnIdx) {
        if (blackboard == null) return;
        if (turnIdx == participants.size() - 1) {
            blackboard.post(Message.system(String.format(
                "=== Round %d Complete ===\n" +
                "All participants have spoken. Moving to Round %d for cross-examination and rebuttals.",
                currentRound + 1, currentRound + 2
            )));
        } else {
            String nextSpeaker = participants.get(turnIdx + 1).getMetadata().name();
            blackboard.post(Message.system(String.format(
                "Next speaker: %s — please respond to the discussion so far.", nextSpeaker
            )));
        }
    }

    private String buildCollaborativePrompt(Agent agent, List<DiscussionTurn> transcript, String topic) {
        StringBuilder sb = new StringBuilder();

        if (transcript.isEmpty()) {
            sb.append("## Multi-Role Collaborative Discussion — Opening Round\n\n");
            sb.append("### Discussion Topic\n").append(topic).append("\n\n");
            sb.append("### Participants\n");
            for (int i = 0; i < participants.size(); i++) {
                Agent p = participants.get(i);
                sb.append(i + 1).append(". **").append(p.getMetadata().name())
                  .append("**: ").append(p.getMetadata().description()).append("\n");
            }
            sb.append("\n### Your Opening Statement\n");
            sb.append("You are **").append(agent.getMetadata().name())
              .append("** (").append(agent.getMetadata().description()).append(").\n\n");
            sb.append("Provide your initial analysis and position. Be specific and data-driven. ");
            sb.append("Do NOT declare a final position yet — this is just the opening round.\n");
        } else {
            sb.append("## Multi-Role Collaborative Discussion — Round ").append(currentRound + 1).append("\n\n");
            sb.append("### Discussion Topic\n").append(topic).append("\n\n");

            sb.append("### Complete Discussion History\n");
            sb.append("Below is everything said so far. Read carefully — your job is to engage with ");
            sb.append("specific arguments made by other participants.\n\n");

            int displayNum = 1;
            int lastRound = -1;
            for (DiscussionTurn turn : transcript) {
                if (turn.round != lastRound) {
                    sb.append("\n===== ROUND ").append(turn.round + 1).append(" =====\n\n");
                    lastRound = turn.round;
                }
                sb.append("**[#").append(displayNum).append("] ")
                  .append(turn.speakerName).append("**:\n");
                sb.append(turn.content).append("\n\n");
                displayNum++;
            }

            sb.append("### Cross-Reference Requirements\n");
            sb.append("You MUST engage with others' arguments:\n");
            sb.append("1. **Quote or cite** at least one specific [#N] from another participant\n");
            sb.append("2. State whether you **agree** or **disagree**, and explain WHY\n");
            sb.append("3. Add a **new insight** that hasn't been mentioned yet\n");
            sb.append("4. If someone challenged your earlier position, **defend or revise** it\n\n");
        }

        sb.append("### Your Turn\n");
        sb.append("You are **").append(agent.getMetadata().name())
          .append("** (").append(agent.getMetadata().description()).append(").\n\n");
        sb.append("Respond in character. Be direct — address others by name. ");
        if (currentRound >= maxRounds - 1 || currentRound >= 1) {
            sb.append("If you believe the discussion should conclude, start your response with ");
            sb.append("**[FINAL POSITION]** and give your definitive recommendation.\n");
        } else {
            sb.append("Do NOT declare a final position yet — there will be more rounds for cross-examination.\n");
        }

        return sb.toString();
    }

    private boolean detectConsensus(List<DiscussionTurn> transcript) {
        if (transcript.size() < participants.size() * 2) {
            return false;
        }

        long allFinalInLastRound = transcript.stream()
            .filter(t -> t.round == currentRound)
            .filter(t -> t.content != null && t.content.toUpperCase().contains("[FINAL POSITION]"))
            .count();

        return allFinalInLastRound >= participants.size();
    }

    private boolean detectMajorityFinalPosition(List<DiscussionTurn> transcript) {
        if (transcript.size() < participants.size()) {
            return false;
        }

        long finalCount = transcript.stream()
            .filter(t -> t.content != null && t.content.toUpperCase().contains("[FINAL POSITION]"))
            .count();

        if (finalCount >= participants.size() / 2 + 1) {
            log.info("Majority signaled final position: {}/{}", finalCount, participants.size());
            return true;
        }
        return false;
    }

    private String buildFinalSummary(List<DiscussionTurn> transcript, String topic) {
        StringBuilder sb = new StringBuilder();
        sb.append("========================================\n");
        sb.append("  MULTI-ROLE COLLABORATIVE DISCUSSION SUMMARY\n");
        sb.append("========================================\n\n");
        sb.append("**Topic:** ").append(topic).append("\n\n");
        sb.append("**Participants:** ");
        sb.append(participants.stream()
            .map(a -> a.getMetadata().name() + " (" + a.getMetadata().description() + ")")
            .collect(Collectors.joining(", ")));
        sb.append("\n\n");

        int lastRound = -1;
        for (DiscussionTurn turn : transcript) {
            if (turn.round != lastRound) {
                sb.append("--- Round ").append(turn.round + 1).append(" ---\n\n");
                lastRound = turn.round;
            }
            String truncated = turn.content != null && turn.content.length() > 400
                ? turn.content.substring(0, 400) + "..."
                : turn.content;
            sb.append("**").append(turn.speakerName).append("** (").append(turn.speakerDescription).append("):\n");
            sb.append("> ").append(truncated).append("\n\n");
        }

        sb.append("========================================\n");
        sb.append("Discussion completed in ").append(lastRound + 1)
          .append(" rounds with ").append(transcript.size()).append(" total contributions.\n");
        sb.append("========================================\n");

        return sb.toString();
    }

    private TokenUsage aggregateTokenUsage(List<AgentExecutionRecord> records) {
        return records.stream()
            .map(r -> r.output().getTokenUsage())
            .filter(Objects::nonNull)
            .reduce(TokenUsage::merge)
            .orElse(TokenUsage.empty());
    }

    private static class DiscussionTurn {
        final int round;
        final int turnIndex;
        final String speakerName;
        final String speakerDescription;
        final com.agentflow.core.annotation.AgentRole role;
        final String content;

        DiscussionTurn(int round, int turnIndex, String speakerName,
                      String speakerDescription, com.agentflow.core.annotation.AgentRole role,
                      String content) {
            this.round = round;
            this.turnIndex = turnIndex;
            this.speakerName = speakerName;
            this.speakerDescription = speakerDescription;
            this.role = role;
            this.content = content;
        }
    }
}