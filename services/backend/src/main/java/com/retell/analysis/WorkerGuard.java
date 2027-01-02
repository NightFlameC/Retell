package com.retell.analysis;

import com.retell.common.ApiException;
import com.retell.config.RetellProperties;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

@Component
public class WorkerGuard {
    private final byte[] expected;

    public WorkerGuard(RetellProperties properties) {
        String token = properties.worker().token();
        this.expected = token == null ? new byte[0] : token.getBytes(StandardCharsets.UTF_8);
    }

    public void requireServiceToken(String supplied) {
        byte[] actual = supplied == null ? new byte[0] : supplied.getBytes(StandardCharsets.UTF_8);
        if (expected.length == 0 || !MessageDigest.isEqual(expected, actual)) {
            throw ApiException.unauthorized("WORKER_UNAUTHORIZED", "Worker 凭证无效");
        }
    }

    public static void requireLease(AnalysisJob job, UUID leaseToken, int attemptCount) {
        if (job.status != JobStatus.RUNNING || job.leaseToken == null || !job.leaseToken.equals(leaseToken)) {
            throw ApiException.conflict("INVALID_LEASE", "任务租约无效或已过期");
        }
        if (job.attemptCount != attemptCount) {
            throw ApiException.conflict("STALE_ATTEMPT", "Worker 尝试已过期");
        }
    }
}
