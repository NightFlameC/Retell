package com.retell.bridge;

import com.retell.ai.common.AiErrorCode;
import com.retell.ai.common.AiException;
import com.retell.ai.common.CurrentUserProvider;
import com.retell.ai.port.CourseAccessPort;
import com.retell.analysis.AnalysisJobRepository;
import com.retell.analysis.TranscriptSegmentRepository;
import com.retell.auth.UserPrincipal;
import com.retell.course.SessionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Registers B-owned implementations for C's ports. C source stays free of course repositories.
 */
@Configuration(proxyBeanMethods = false)
public class CloudAiBridgeConfiguration {

    @Bean
    @Primary
    public CurrentUserProvider retellCurrentUserProvider() {
        return () -> {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof UserPrincipal principal) {
                return principal.id();
            }
            throw new AiException(AiErrorCode.AUTH_TOKEN_EXPIRED, "Authentication required");
        };
    }

    @Bean
    @Primary
    public CourseAccessPort retellCourseAccessPort(SessionService sessions, AnalysisJobRepository jobs,
                                                   TranscriptSegmentRepository segments) {
        return new DatabaseCourseAccessPort(sessions, jobs, segments);
    }
}
