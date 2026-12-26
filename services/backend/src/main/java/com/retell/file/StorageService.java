package com.retell.file;

import com.retell.common.ApiException;
import com.retell.config.RetellProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.http.Method;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

@Service
public class StorageService {
    private static final Logger log = LoggerFactory.getLogger(StorageService.class);
    private final MinioClient internal;
    private final MinioClient publicClient;
    private final RetellProperties.Storage config;
    private volatile boolean bucketReady;

    public StorageService(RetellProperties properties) {
        this.config = properties.storage();
        this.internal = client(config.endpoint());
        this.publicClient = client(config.publicEndpoint());
    }

    private MinioClient client(String endpoint) {
        return MinioClient.builder()
                .endpoint(endpoint)
                .credentials(config.accessKey(), config.secretKey())
                .region(config.region())
                .build();
    }

    public void ensureBucket() {
        if (bucketReady) return;
        synchronized (this) {
            if (bucketReady) return;
            try {
                boolean exists = internal.bucketExists(BucketExistsArgs.builder().bucket(config.bucket()).build());
                if (!exists) {
                    internal.makeBucket(MakeBucketArgs.builder().bucket(config.bucket()).build());
                }
                bucketReady = true;
            } catch (Exception ex) {
                throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                        "STORAGE_UNAVAILABLE", "对象存储暂时不可用，请稍后重试");
            }
        }
    }

    public PresignedUrl presignPut(String key, String contentType) {
        ensureBucket();
        try {
            String url = publicClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                    .method(Method.PUT).bucket(config.bucket()).object(key)
                    .expiry(config.urlTtlMinutes(), TimeUnit.MINUTES).build());
            return new PresignedUrl(url, Instant.now().plusSeconds(config.urlTtlMinutes() * 60L));
        } catch (Exception ex) {
            throw storageUnavailable();
        }
    }

    public PresignedUrl presignGet(String key) {
        ensureBucket();
        try {
            String url = publicClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                    .method(Method.GET).bucket(config.bucket()).object(key)
                    .expiry(config.urlTtlMinutes(), TimeUnit.MINUTES).build());
            return new PresignedUrl(url, Instant.now().plusSeconds(config.urlTtlMinutes() * 60L));
        } catch (Exception ex) {
            throw storageUnavailable();
        }
    }

    public StoredObject stat(String key) {
        try {
            StatObjectResponse value = internal.statObject(StatObjectArgs.builder()
                    .bucket(config.bucket()).object(key).build());
            return new StoredObject(value.size(), value.contentType());
        } catch (Exception ex) {
            return null;
        }
    }

    public void deleteObjectBestEffort(String key) {
        try {
            internal.removeObject(RemoveObjectArgs.builder().bucket(config.bucket()).object(key).build());
        } catch (Exception ex) {
            log.warn("Object cleanup deferred key={} reason={}", key, ex.getClass().getSimpleName());
        }
    }

    private ApiException storageUnavailable() {
        return new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                "STORAGE_UNAVAILABLE", "对象存储暂时不可用，请稍后重试");
    }

    public record PresignedUrl(String url, Instant expiresAt) {}
    public record StoredObject(long size, String contentType) {}
}
