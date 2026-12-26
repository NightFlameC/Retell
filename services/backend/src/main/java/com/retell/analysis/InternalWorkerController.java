package com.retell.analysis;

import com.retell.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/internal/v1/analysis-jobs")
public class InternalWorkerController {
    private final AnalysisService service;
    private final WorkerGuard guard;

    public InternalWorkerController(AnalysisService service, WorkerGuard guard) {
        this.service = service;
        this.guard = guard;
    }

    @PostMapping("/{jobId}/complete")
    public ApiResponse<JobView> complete(@PathVariable UUID jobId,
                                         @RequestHeader(value = "X-Worker-Token", required = false) String token,
                                         @Valid @RequestBody LeaseCallback request) {
        guard.requireServiceToken(token);
        return ApiResponse.of(service.complete(jobId, request.leaseToken(), request.attemptCount()));
    }

    @PostMapping("/{jobId}/fail")
    public ApiResponse<JobView> fail(@PathVariable UUID jobId,
                                     @RequestHeader(value = "X-Worker-Token", required = false) String token,
                                     @Valid @RequestBody FailureCallback request) {
        guard.requireServiceToken(token);
        return ApiResponse.of(service.fail(jobId, request.leaseToken(), request.attemptCount(),
                request.retryable(), request.errorCode(), request.errorMessage()));
    }

    public record LeaseCallback(@NotNull UUID leaseToken, @PositiveOrZero int attemptCount) {}
    public record FailureCallback(@NotNull UUID leaseToken, @PositiveOrZero int attemptCount,
                                  boolean retryable, @NotBlank @Size(max = 80) String errorCode,
                                  @Size(max = 500) String errorMessage) {}
}
