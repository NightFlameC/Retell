package com.retell.analysis;

import com.retell.auth.UserPrincipal;
import com.retell.common.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class AnalysisController {
    private final AnalysisService service;

    public AnalysisController(AnalysisService service) {
        this.service = service;
    }

    @GetMapping("/sessions/{sessionId}/analysis-jobs")
    public ApiResponse<List<JobView>> list(@PathVariable UUID sessionId,
                                           @AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(service.list(sessionId, principal.id()));
    }

    @PostMapping("/sessions/{sessionId}/analysis-jobs")
    public ApiResponse<JobView> create(@PathVariable UUID sessionId,
                                       @AuthenticationPrincipal UserPrincipal principal,
                                       @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                       @Valid @RequestBody(required = false) CreateRequest request) {
        List<UUID> ids = request == null ? null : request.assetIds();
        return ApiResponse.of(service.create(sessionId, principal.id(), ids, key));
    }

    @GetMapping("/analysis-jobs/{jobId}")
    public ApiResponse<JobView> get(@PathVariable UUID jobId,
                                    @AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(service.get(jobId, principal.id()));
    }

    public record CreateRequest(List<UUID> assetIds) {}
}
