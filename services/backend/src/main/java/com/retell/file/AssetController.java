package com.retell.file;

import com.retell.auth.UserPrincipal;
import com.retell.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class AssetController {
    private final AssetService service;

    public AssetController(AssetService service) {
        this.service = service;
    }

    @GetMapping("/sessions/{sessionId}/assets")
    public ApiResponse<List<AssetView>> list(@PathVariable UUID sessionId,
                                             @AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(service.list(sessionId, principal.id()));
    }

    @PostMapping("/sessions/{sessionId}/assets/presign")
    public ApiResponse<AssetService.UploadTicket> presign(@PathVariable UUID sessionId,
                                                          @AuthenticationPrincipal UserPrincipal principal,
                                                          @Valid @RequestBody PresignRequest request) {
        return ApiResponse.of(service.presign(sessionId, principal.id(), request.filename(),
                request.contentType(), request.sizeBytes()));
    }

    @PostMapping("/assets/{assetId}/complete")
    public ApiResponse<AssetView> complete(@PathVariable UUID assetId,
                                           @AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(service.complete(assetId, principal.id()));
    }

    @GetMapping("/assets/{assetId}/download-url")
    public ApiResponse<AssetService.DownloadTicket> download(@PathVariable UUID assetId,
                                                              @AuthenticationPrincipal UserPrincipal principal) {
        return ApiResponse.of(service.download(assetId, principal.id()));
    }

    @DeleteMapping("/assets/{assetId}")
    public ApiResponse<Map<String, Boolean>> delete(@PathVariable UUID assetId,
                                                    @AuthenticationPrincipal UserPrincipal principal) {
        service.delete(assetId, principal.id());
        return ApiResponse.of(Map.of("deleted", true));
    }

    public record PresignRequest(@NotBlank @Size(max = 255) String filename,
                                 @NotBlank @Size(max = 120) String contentType,
                                 @Positive Long sizeBytes) {}
}
