package com.retell.recap;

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
import java.util.UUID;

@Service
public class RecapService {
    private static final Type STRING_LIST = new TypeToken<List<String>>() {}.getType();
    private final SessionRecapRepository recaps;
    private final AnalysisJobRepository jobs;
    private final SessionService sessions;
    private final Gson gson = new Gson();

    public RecapService(SessionRecapRepository recaps, AnalysisJobRepository jobs, SessionService sessions) {
        this.recaps = recaps;
        this.jobs = jobs;
        this.sessions = sessions;
    }

    @Transactional(readOnly = true)
    public RecapView get(UUID sessionId, UUID ownerId) {
        sessions.require(sessionId, ownerId);
        var job = jobs.findFirstBySessionIdAndStatusInOrderByCreatedAtDesc(sessionId, List.of(JobStatus.SUCCEEDED))
                .orElseThrow(() -> ApiException.notFound("RECAP_NOT_READY", "尚未生成回讲小结"));
        SessionRecap recap = recaps.findByJobId(job.id)
                .orElseThrow(() -> ApiException.notFound("RECAP_NOT_READY", "尚未生成回讲小结"));
        return new RecapView(recap.id, recap.jobId, recap.summary, gson.fromJson(recap.keyPoints, STRING_LIST),
                recap.provenance, recap.createdAt);
    }
}
