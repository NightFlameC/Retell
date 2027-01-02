package com.retell.analysis;

import com.retell.common.ApiException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WorkerGuardTest {
    @Test
    void matchingRunningLeaseAndAttemptAreAccepted() {
        AnalysisJob job = new AnalysisJob();
        job.status = JobStatus.RUNNING;
        job.leaseToken = UUID.randomUUID();
        job.attemptCount = 2;
        assertDoesNotThrow(() -> WorkerGuard.requireLease(job, job.leaseToken, 2));
    }

    @Test
    void oldAttemptAndCompletedJobAreRejected() {
        AnalysisJob job = new AnalysisJob();
        job.status = JobStatus.RUNNING;
        job.leaseToken = UUID.randomUUID();
        job.attemptCount = 2;
        assertThrows(ApiException.class, () -> WorkerGuard.requireLease(job, job.leaseToken, 1));
        assertThrows(ApiException.class, () -> WorkerGuard.requireLease(job, UUID.randomUUID(), 2));
        job.status = JobStatus.SUCCEEDED;
        assertThrows(ApiException.class, () -> WorkerGuard.requireLease(job, job.leaseToken, 2));
    }
}
