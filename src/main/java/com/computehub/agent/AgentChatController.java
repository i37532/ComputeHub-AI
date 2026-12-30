package com.computehub.agent;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentChatController {

    private final AgentOrchestratorService orchestratorService;

    @PostMapping("/chat")
    public AgentResponse chat(@RequestBody ChatRequest request) {
        return orchestratorService.chat(request.getSessionId(), request.getTenantId(), request.getMessage(), null);
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody ChatRequest request) {
        SseEmitter emitter = new SseEmitter(120_000L);
        CompletableFuture.runAsync(() -> {
            try {
                orchestratorService.chat(
                        request.getSessionId(),
                        request.getTenantId(),
                        request.getMessage(),
                        event -> {
                            try {
                                emitter.send(SseEmitter.event().name(event.getType()).data(event));
                            } catch (IOException io) {
                                emitter.completeWithError(io);
                            }
                        }
                );
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    @Data
    public static class ChatRequest {
        private String sessionId;
        private String tenantId;
        private String message;
    }
}
