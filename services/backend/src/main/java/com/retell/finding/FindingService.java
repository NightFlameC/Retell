package com.retell.finding;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.retell.analysis.AnalysisJobRepository;
import com.retell.analysis.JobStatus;
import com.retell.common.ApiException;
import com.retell.course.SessionService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class FindingService {
    private static final Type REF_LIST = new TypeToken<List<Map<String, Object>>>() {}.getType();
    private final FindingRepository findings;
    private final AnalysisJobRepository jobs;
    private final SessionService sessions;
    private final Gson gson = new Gson();

    public FindingService(FindingRepository findings, AnalysisJobRepository jobs, SessionService sessions) {
        this.findings = findings;
        this.jobs = jobs;
        this.sessions = sessions;
    }

    @Transactional(readOnly = true)
    public List<FindingView> list(UUID sessionId, UUID ownerId) {
        sessions.require(sessionId, ownerId);
        var job = jobs.findFirstBySessionIdAndStatusInOrderByCreatedAtDesc(sessionId, List.of(JobStatus.SUCCEEDED));
        if (job.isEmpty()) return List.of();
        return findings.findByJobIdOrderBySeqAsc(job.get().id).stream()
                .map(f -> FindingView.from(f, gson.fromJson(f.sourceRefs, REF_LIST))).toList();
    }
}
