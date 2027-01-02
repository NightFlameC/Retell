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

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/courses")
public class CourseController {
    private final CourseService service;

    public CourseController(CourseService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<CourseView>> list(@AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(service.list(principal.id()));
    }

    @PostMapping
    public ApiResponse<CourseView> create(@AuthenticationPrincipal UserPrincipal principal,
                                          @Valid @RequestBody CourseRequest request) {
        return ApiResponse.of(service.create(principal.id(), request.name(), request.description()));
    }

    @GetMapping("/{courseId}")
    public ApiResponse<CourseView> get(@PathVariable UUID courseId,
                                       @AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(service.get(courseId, principal.id()));
    }

    @PatchMapping("/{courseId}")
    public ApiResponse<CourseView> update(@PathVariable UUID courseId,
                                          @AuthenticationPrincipal UserPrincipal principal,
                                          @RequestBody CoursePatch request) {
        return ApiResponse.of(service.update(courseId, principal.id(), request.name(), request.description()));
    }

    @DeleteMapping("/{courseId}")
    public ApiResponse<Map<String, Boolean>> delete(@PathVariable UUID courseId,
                                                    @AuthenticationPrincipal UserPrincipal principal) {
        service.delete(courseId, principal.id());
        return ApiResponse.of(Map.of("deleted", true));
    }

    public record CourseRequest(@NotBlank @Size(max = 160) String name,
                                @Size(max = 1000) String description) {}
    public record CoursePatch(@Size(max = 160) String name, @Size(max = 1000) String description) {}
}
