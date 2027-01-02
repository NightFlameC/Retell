package com.retell.analysis;

import com.google.gson.Gson;
import com.retell.ai.AiDraft;
import com.retell.ai.FindingDraft;
import com.retell.ai.LlmGateway;
import com.retell.common.ApiException;
import com.retell.config.RetellProperties;
import com.retell.course.LearningSession;
import com.retell.course.SessionService;
import com.retell.file.Asset;
import com.retell.file.AssetRepository;
import com.retell.file.AssetStatus;
import com.retell.finding.Finding;
import com.retell.finding.FindingRepository;
import com.retell.finding.FindingStatus;
import com.retell.recap.SessionRecap;
import com.retell.recap.SessionRecapRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class AnalysisService {
    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);
    private final AnalysisJobRepository jobs;
    private final AnalysisJobAssetRepository jobAssets;
    private final AssetRepository assets;
    private final SessionService sessions;
    private final TranscriptSegmentRepository segments;
    private final FindingRepository findings;
    private final SessionRecapRepository recaps;
    private final LlmGateway llm;
    private final RetellProperties properties;
    private final Gson gson = new Gson();

    public AnalysisService(AnalysisJobRepository jobs, AnalysisJobAssetRepository jobAssets,
                           AssetRepository assets, SessionService sessions,
                           TranscriptSegmentRepository segments, FindingRepository findings,
                           SessionRecapRepository recaps, LlmGateway llm, RetellProperties properties) {
        this.jobs = jobs;
        this.jobAssets = jobAssets;
        this.assets = assets;
        this.sessions = sessions;
        this.segments = segments;
        this.findings = findings;
        this.recaps = recaps;
        this.llm = llm;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public List<JobView> list(UUID sessionId, UUID ownerId) {
        sessions.require(sessionId, ownerId);
        return jobs.findBySessionIdOrderByCreatedAtDesc(sessionId).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public JobView get(UUID jobId, UUID ownerId) {
        AnalysisJob job = jobs.findByIdAndRequestedBy(jobId, ownerId)
                .orElseThrow(() -> ApiException.notFound("JOB_NOT_FOUND", "分析任务不存在"));
        return view(job);
    }

    @Transactional
    public JobView create(UUID sessionId, UUID ownerId, List<UUID> requestedAssetIds, String idempotencyKey) {
        LearningSession session = sessions.require(sessionId, ownerId);
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim();
        if (key != null && key.length() > 120) throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY", "幂等键过长");
        if (key != null) {
            var previous = jobs.findByRequestedByAndIdempotencyKey(ownerId, key);
            if (previous.isPresent()) {
                if (!previous.get().sessionId.equals(sessionId)) {
                    throw ApiException.conflict("IDEMPOTENCY_KEY_REUSED", "幂等键已用于其他课次");
                }
                return view(previous.get());
            }
        }
        var active = jobs.findFirstBySessionIdAndStatusInOrderByCreatedAtDesc(sessionId,
                List.of(JobStatus.PENDING, JobStatus.RUNNING));
        if (active.isPresent()) return view(active.get());

        List<Asset> inputs;
        if (requestedAssetIds == null || requestedAssetIds.isEmpty()) {
            inputs = assets.findBySessionIdOrderByCreatedAtAsc(sessionId).stream()
                    .filter(a -> a.status == AssetStatus.UPLOADED).toList();
        } else {
            List<UUID> ids = new ArrayList<>(new LinkedHashSet<>(requestedAssetIds));
            Map<UUID, Asset> found = assets.findAllById(ids).stream()
                    .collect(Collectors.toMap(a -> a.id, Function.identity()));
            inputs = new ArrayList<>();
            for (UUID id : ids) {
                Asset asset = found.get(id);
                if (asset == null || !asset.sessionId.equals(sessionId)) {
                    throw ApiException.badRequest("ASSET_NOT_IN_SESSION", "素材不属于该课次");
                }
                if (asset.status != AssetStatus.UPLOADED) {
                    throw ApiException.conflict("ASSET_NOT_UPLOADED", "素材尚未上传完成");
                }
                inputs.add(asset);
            }
        }
        if (inputs.isEmpty()) throw ApiException.badRequest("NO_UPLOADED_ASSETS", "请先上传至少一个素材");

        Instant now = Instant.now();
        AnalysisJob job = new AnalysisJob();
        job.id = UUID.randomUUID();
        job.sessionId = session.id;
        job.requestedBy = ownerId;
        job.mode = JobMode.MOCK;
        job.status = JobStatus.PENDING;
        job.progress = 0;
        job.attemptCount = 0;
        job.maxAttempts = properties.jobs().maxAttempts();
        job.idempotencyKey = key;
        job.createdAt = now;
        job.updatedAt = now;
        jobs.save(job);
        for (Asset input : inputs) {
            AnalysisJobAsset link = new AnalysisJobAsset();
            link.jobId = job.id;
            link.assetId = input.id;
            jobAssets.save(link);
        }
        return view(job);
    }

    @Transactional
    public JobView complete(UUID jobId, UUID leaseToken, int attemptCount) {
        AnalysisJob job = locked(jobId);
        if (job.status == JobStatus.SUCCEEDED) return view(job);
        WorkerGuard.requireLease(job, leaseToken, attemptCount);
        List<TranscriptSegment> produced = segments.findByJobIdOrderBySeqAsc(job.id);
        if (produced.isEmpty()) throw ApiException.conflict("OUTPUT_MISSING", "任务尚未写入可验证的中间结果");

        Instant now = Instant.now();
        job.status = JobStatus.SUCCEEDED;
        job.progress = 100;
        job.finishedAt = now;
        job.updatedAt = now;
        job.leaseExpiresAt = null;
        job.lastErrorCode = null;
        job.lastErrorMessage = null;
        jobs.save(job);
        writeMockResults(job, produced, now);
        return view(job);
    }

    @Transactional
    public JobView fail(UUID jobId, UUID leaseToken, int attemptCount, boolean retryable,
                        String errorCode, String errorMessage) {
        AnalysisJob job = locked(jobId);
        if (job.status == JobStatus.FAILED) return view(job);
        WorkerGuard.requireLease(job, leaseToken, attemptCount);
        Instant now = Instant.now();
        job.updatedAt = now;
        job.lastErrorCode = clean(errorCode, "WORKER_ERROR", 80);
        job.lastErrorMessage = clean(errorMessage, "处理失败", 500);
        job.leaseOwner = null;
        job.leaseToken = null;
        job.leaseExpiresAt = null;
        if (retryable && job.attemptCount < job.maxAttempts) {
            job.status = JobStatus.PENDING;
            job.progress = 0;
        } else {
            job.status = JobStatus.FAILED;
            job.finishedAt = now;
        }
        jobs.save(job);
        return view(job);
    }

    @Scheduled(fixedDelayString = "${retell.jobs.sweep-delay-ms:30000}")
    @Transactional
    public void sweepExhaustedLeases() {
        int changed = jobs.failExhaustedExpired(Instant.now());
        if (changed > 0) log.warn("Expired jobs marked FAILED count={}", changed);
    }

    private AnalysisJob locked(UUID jobId) {
        return jobs.findForUpdate(jobId)
                .orElseThrow(() -> ApiException.notFound("JOB_NOT_FOUND", "分析任务不存在"));
    }

    private void writeMockResults(AnalysisJob job, List<TranscriptSegment> produced, Instant now) {
        if (!findings.findByJobIdOrderBySeqAsc(job.id).isEmpty()) return;
        AiDraft draft = llm.generate(produced);
        int seq = 0;
        for (FindingDraft item : draft.findings()) {
            Finding finding = new Finding();
            finding.id = UUID.randomUUID();
            finding.sessionId = job.sessionId;
            finding.jobId = job.id;
            finding.seq = seq++;
            finding.type = item.type();
            finding.title = item.title();
            finding.detail = item.detail();
            finding.sourceRefs = gson.toJson(item.sourceRefs());
            finding.confidence = BigDecimal.valueOf(item.confidence());
            finding.status = FindingStatus.OPEN;
            finding.provenance = job.mode.name();
            finding.createdAt = now;
            finding.updatedAt = now;
            findings.save(finding);
        }
        SessionRecap recap = new SessionRecap();
        recap.id = UUID.randomUUID();
        recap.sessionId = job.sessionId;
        recap.jobId = job.id;
        recap.summary = draft.summary();
        recap.keyPoints = gson.toJson(draft.keyPoints());
        recap.provenance = job.mode.name();
        recap.createdAt = now;
        recap.updatedAt = now;
        recaps.save(recap);
    }

    public JobView view(AnalysisJob job) {
        List<UUID> inputIds = jobAssets.findByJobId(job.id).stream().map(a -> a.assetId).toList();
        return new JobView(job.id, job.sessionId, job.mode, job.status, job.progress, job.attemptCount,
                job.maxAttempts, inputIds, job.lastErrorCode, job.lastErrorMessage, job.createdAt,
                job.updatedAt, job.finishedAt);
    }

    private static String clean(String value, String fallback, int max) {
        if (value == null || value.isBlank()) return fallback;
        String trimmed = value.replaceAll("[\\p{Cntrl}]", " ").trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }
}
