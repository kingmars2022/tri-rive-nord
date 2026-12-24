package com.tririvenord.assistant;

import com.tririvenord.assistant.dto.AssistantAnswer;
import com.tririvenord.assistant.dto.AssistantRequest;
import com.tririvenord.common.ClientAddress;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/assistant")
public class AssistantController {
    private final AssistantService service;
    private final AssistantRateLimiter rateLimiter;
    private final ClientAddress clientAddress;

    public AssistantController(AssistantService service, AssistantRateLimiter rateLimiter,
                               ClientAddress clientAddress) {
        this.service = service;
        this.rateLimiter = rateLimiter;
        this.clientAddress = clientAddress;
    }

    @PostMapping("/ask")
    public AssistantAnswer ask(@Valid @RequestBody AssistantRequest request, HttpServletRequest http) {
        rateLimiter.check(clientAddress.of(http));
        return service.ask(request);
    }
}
