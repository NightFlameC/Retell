package com.retell.course;

import com.retell.auth.UserPrincipal;
import com.retell.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class SessionController {
    private final SessionService service;

    public SessionController(SessionService service) {
        this.service = service;
    }

    @GetMapping("/courses/{courseId}/sessions")
    public ApiResponse<List<SessionView>> list(@PathVariable UUID courseId,
                                               @AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(service.list(courseId, principal.id()));
    }

    @PostMapping("/courses/{courseId}/sessions")
    public ApiResponse<SessionView> create(@PathVariable UUID courseId,
                                           @AuthenticationPrincipal UserPrincipal principal,
                                           @Valid @RequestBody SessionRequest request) {
        return ApiResponse.of(service.create(courseId, principal.id(), request.title(), request.startedAt(),
                request.location()));
    }

    @GetMapping("/sessions/{sessionId}")
    public ApiResponse<SessionView> get(@PathVariable UUID sessionId,
                                        @AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(service.get(sessionId, principal.id()));
    }

    @PatchMapping("/sessions/{sessionId}")
    public ApiResponse<SessionView> update(@PathVariable UUID sessionId,
                                           @AuthenticationPrincipal UserPrincipal principal,
                                           @RequestBody SessionPatch request) {
        return ApiResponse.of(service.update(sessionId, principal.id(), request.title(), request.startedAt(),
                request.location()));
    }

    @DeleteMapping("/sessions/{sessionId}")
    public ApiResponse<Map<String, Boolean>> delete(@PathVariable UUID sessionId,
                                                    @AuthenticationPrincipal UserPrincipal principal) {
        service.delete(sessionId, principal.id());
        return ApiResponse.of(Map.of("deleted", true));
    }

    public record SessionRequest(@NotBlank @Size(max = 200) String title, Instant startedAt,
                                 @Size(max = 200) String location) {}
    public record SessionPatch(@Size(max = 200) String title, Instant startedAt,
                               @Size(max = 200) String location) {}
}
