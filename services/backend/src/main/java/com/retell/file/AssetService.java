package com.retell.file;

import com.retell.analysis.AnalysisJobAssetRepository;
import com.retell.common.ApiException;
import com.retell.common.AfterCommit;
import com.retell.config.RetellProperties;
import com.retell.course.LearningSession;
import com.retell.course.SessionService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class AssetService {
    private static final Set<String> TYPES = Set.of(
            "audio/mpeg", "audio/mp4", "audio/x-m4a", "audio/wav", "audio/x-wav", "audio/webm",
            "audio/ogg", "audio/aac", "application/pdf", "image/jpeg", "image/png", "image/webp",
            "text/plain", "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation");
    private final AssetRepository assets;
    private final SessionService sessions;
    private final StorageService storage;
    private final RetellProperties properties;
    private final AnalysisJobAssetRepository jobAssets;

    public AssetService(AssetRepository assets, SessionService sessions, StorageService storage,
                        RetellProperties properties, AnalysisJobAssetRepository jobAssets) {
        this.assets = assets;
        this.sessions = sessions;
        this.storage = storage;
        this.properties = properties;
        this.jobAssets = jobAssets;
    }

    @Transactional(readOnly = true)
    public List<AssetView> list(UUID sessionId, UUID ownerId) {
        sessions.require(sessionId, ownerId);
        return assets.findBySessionIdOrderByCreatedAtAsc(sessionId).stream().map(AssetView::from).toList();
    }

    @Transactional
    public UploadTicket presign(UUID sessionId, UUID ownerId, String filename, String contentType, long sizeBytes) {
        LearningSession session = sessions.require(sessionId, ownerId);
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        if (!TYPES.contains(type)) throw ApiException.badRequest("UNSUPPORTED_FILE_TYPE", "不支持该文件类型");
        long max = properties.storage().maxUploadBytes();
        if (sizeBytes <= 0 || sizeBytes > max) {
            throw ApiException.badRequest("INVALID_FILE_SIZE", "文件大小不合法或超过限制");
        }
        String cleanName = cleanFilename(filename);
        String key = "users/" + ownerId + "/sessions/" + sessionId + "/" + UUID.randomUUID()
                + extension(cleanName);
        Instant now = Instant.now();
        Asset asset = new Asset();
        asset.id = UUID.randomUUID();
        asset.sessionId = sessionId;
        asset.uploaderId = ownerId;
        asset.kind = kind(type);
        asset.filename = cleanName;
        asset.contentType = type;
        asset.sizeBytes = sizeBytes;
        asset.objectKey = key;
        asset.status = AssetStatus.PENDING_UPLOAD;
        asset.createdAt = now;
        asset.updatedAt = now;
        assets.save(asset);
        StorageService.PresignedUrl signed = storage.presignPut(key, type);
        return new UploadTicket(asset.id, signed.url(), "PUT", java.util.Map.of("Content-Type", type),
                signed.expiresAt());
    }

    @Transactional
    public AssetView complete(UUID assetId, UUID ownerId) {
        Asset asset = assets.findByIdAndUploaderId(assetId, ownerId)
                .orElseThrow(() -> ApiException.notFound("ASSET_NOT_FOUND", "素材不存在"));
        sessions.require(asset.sessionId, ownerId);
        if (asset.status == AssetStatus.UPLOADED) return AssetView.from(asset);
        StorageService.StoredObject stored = storage.stat(asset.objectKey);
        if (stored == null) throw ApiException.badRequest("UPLOAD_NOT_FOUND", "尚未检测到已上传的文件");
        if (stored.size() <= 0 || stored.size() != asset.sizeBytes) {
            throw ApiException.badRequest("UPLOAD_SIZE_MISMATCH", "上传文件大小与申请时不一致");
        }
        if (stored.size() > properties.storage().maxUploadBytes()) {
            throw ApiException.badRequest("FILE_TOO_LARGE", "文件超过大小限制");
        }
        asset.status = AssetStatus.UPLOADED;
        asset.updatedAt = Instant.now();
        return AssetView.from(assets.save(asset));
    }

    @Transactional(readOnly = true)
    public DownloadTicket download(UUID assetId, UUID ownerId) {
        Asset asset = assets.findByIdAndUploaderId(assetId, ownerId)
                .orElseThrow(() -> ApiException.notFound("ASSET_NOT_FOUND", "素材不存在"));
        sessions.require(asset.sessionId, ownerId);
        if (asset.status != AssetStatus.UPLOADED) {
            throw ApiException.conflict("ASSET_NOT_UPLOADED", "素材尚未上传完成");
        }
        StorageService.PresignedUrl signed = storage.presignGet(asset.objectKey);
        return new DownloadTicket(asset.id, asset.filename, signed.url(), signed.expiresAt());
    }

    @Transactional
    public void delete(UUID assetId, UUID ownerId) {
        Asset asset = assets.findByIdAndUploaderId(assetId, ownerId)
                .orElseThrow(() -> ApiException.notFound("ASSET_NOT_FOUND", "素材不存在"));
        sessions.require(asset.sessionId, ownerId);
        if (jobAssets.existsByAssetId(assetId)) {
            throw ApiException.conflict("ASSET_IN_USE", "素材已被分析任务引用，不能删除");
        }
        String key = asset.objectKey;
        assets.delete(asset);
        AfterCommit.run(() -> storage.deleteObjectBestEffort(key));
    }

    private static String cleanFilename(String name) {
        if (name == null || name.isBlank()) throw ApiException.badRequest("INVALID_FILENAME", "文件名不能为空");
        String value = name.replace('\\', '/');
        value = value.substring(value.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "").trim();
        if (value.isBlank()) throw ApiException.badRequest("INVALID_FILENAME", "文件名不能为空");
        return value.length() > 200 ? value.substring(value.length() - 200) : value;
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "";
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return ext.isEmpty() || ext.length() > 10 ? "" : "." + ext;
    }

    private static AssetKind kind(String type) {
        if (type.startsWith("audio/")) return AssetKind.AUDIO;
        if (type.startsWith("image/")) return AssetKind.IMAGE;
        if (type.startsWith("text/")) return AssetKind.NOTE;
        return AssetKind.SLIDE;
    }

    public record UploadTicket(UUID assetId, String uploadUrl, String method, java.util.Map<String, String> headers,
                               Instant expiresAt) {}
    public record DownloadTicket(UUID assetId, String filename, String downloadUrl, Instant expiresAt) {}
}
