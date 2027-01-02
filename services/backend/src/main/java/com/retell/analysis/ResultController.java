package com.retell.analysis;

import com.retell.auth.UserPrincipal;
import com.retell.common.ApiResponse;
import com.retell.course.SessionService;
import com.retell.finding.FindingService;
import com.retell.finding.FindingView;
import com.retell.recap.RecapService;
import com.retell.recap.RecapView;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/sessions/{sessionId}")
public class ResultController {
    private final SessionService sessions;
    private final AnalysisJobRepository jobs;
    private final TranscriptSegmentRepository segments;
    private final FindingService findings;
    private final RecapService recaps;

    public ResultController(SessionService sessions, AnalysisJobRepository jobs,
                            TranscriptSegmentRepository segments, FindingService findings, RecapService recaps) {
        this.sessions = sessions;
        this.jobs = jobs;
        this.segments = segments;
        this.findings = findings;
        this.recaps = recaps;
    }

    @GetMapping("/timeline")
    @Transactional(readOnly = true)
    public ApiResponse<TimelineView> timeline(@PathVariable UUID sessionId,
                                               @AuthenticationPrincipal UserPrincipal principal) {
        sessions.require(sessionId, principal.id());
        var job = jobs.findFirstBySessionIdAndStatusInOrderByCreatedAtDesc(sessionId, List.of(JobStatus.SUCCEEDED));
        if (job.isEmpty()) return ApiResponse.of(new TimelineView(null, null, List.of()));
        return ApiResponse.of(new TimelineView(job.get().id, job.get().mode.name(),
                segments.findByJobIdOrderBySeqAsc(job.get().id).stream().map(TranscriptSegmentView::from).toList()));
    }

    @GetMapping("/findings")
    public ApiResponse<List<FindingView>> findings(@PathVariable UUID sessionId,
                                                    @AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(findings.list(sessionId, principal.id()));
    }

    @GetMapping("/recap")
    public ApiResponse<RecapView> recap(@PathVariable UUID sessionId,
                                        @AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(recaps.get(sessionId, principal.id()));
    }

    public record TimelineView(UUID jobId, String provenance, List<TranscriptSegmentView> segments) {}
}
