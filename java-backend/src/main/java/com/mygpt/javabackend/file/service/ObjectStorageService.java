package com.mygpt.javabackend.file.service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.system.service.AdminConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
public class ObjectStorageService {

    private static final DateTimeFormatter AMZ_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private static final String SERVICE = "s3";

    private final AdminConfigService adminConfigService;
    private final HttpClient httpClient;

    public ObjectStorageService(AdminConfigService adminConfigService) {
        this.adminConfigService = adminConfigService;
        this.httpClient = HttpClient.newHttpClient();
    }

    public boolean isEnabled() {
        return adminConfigService.isObjectStorageEnabled();
    }

    public UploadResult upload(byte[] bytes, String fileId, String filename, String contentType) {
        if (!isEnabled()) {
            return null;
        }

        StorageConfig config = StorageConfig.from(adminConfigService.getObjectStorageConfig());
        config.validate();
        String key = buildObjectKey(config.pathPrefix(), fileId, filename);
        URI uri = URI.create(resolvePutUrl(config, key));
        String publicUrl = resolvePublicUrl(config, key);

        try {
            SignedHeaders signedHeaders = signedHeaders(config, uri, bytes, contentType);
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
                    .header("Content-Type", normalizeContentType(contentType))
                    .header("x-amz-content-sha256", signedHeaders.payloadHash())
                    .header("x-amz-date", signedHeaders.amzDate())
                    .header("Authorization", signedHeaders.authorization())
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw new BusinessException("对象存储上传失败: HTTP " + response.statusCode() + bodyExcerpt(response.body()));
            }

            return new UploadResult(key, publicUrl);
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            log.warn("对象存储上传失败: key={}, message={}", key, exception.getMessage(), exception);
            throw new BusinessException("对象存储上传失败: " + rootMessage(exception));
        }
    }

    private SignedHeaders signedHeaders(StorageConfig config, URI uri, byte[] bytes, String contentType) throws Exception {
        Instant now = Instant.now();
        String amzDate = AMZ_DATE_FORMAT.format(now);
        String dateStamp = DATE_STAMP_FORMAT.format(now);
        String region = StringUtils.hasText(config.region()) ? config.region() : "us-east-1";
        String payloadHash = sha256Hex(bytes);
        String canonicalUri = uri.getRawPath();
        String canonicalHeaders = ""
                + "content-type:" + normalizeContentType(contentType) + "\n"
                + "host:" + uri.getHost() + "\n"
                + "x-amz-content-sha256:" + payloadHash + "\n"
                + "x-amz-date:" + amzDate + "\n";
        String signedHeaders = "content-type;host;x-amz-content-sha256;x-amz-date";
        String canonicalRequest = "PUT\n"
                + canonicalUri + "\n"
                + "\n"
                + canonicalHeaders + "\n"
                + signedHeaders + "\n"
                + payloadHash;
        String credentialScope = dateStamp + "/" + region + "/" + SERVICE + "/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n"
                + amzDate + "\n"
                + credentialScope + "\n"
                + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
        byte[] signingKey = signingKey(config.secretKey(), dateStamp, region);
        String signature = hmacHex(signingKey, stringToSign);
        String authorization = "AWS4-HMAC-SHA256 "
                + "Credential=" + config.accessKey() + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders
                + ", Signature=" + signature;
        return new SignedHeaders(amzDate, payloadHash, authorization);
    }

    private byte[] signingKey(String secretKey, String dateStamp, String region) throws Exception {
        byte[] kDate = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), dateStamp);
        byte[] kRegion = hmac(kDate, region);
        byte[] kService = hmac(kRegion, SERVICE);
        return hmac(kService, "aws4_request");
    }

    private byte[] hmac(byte[] key, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    private String hmacHex(byte[] key, String data) throws Exception {
        return HexFormat.of().formatHex(hmac(key, data));
    }

    private String sha256Hex(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(data));
    }

    private String buildObjectKey(String pathPrefix, String fileId, String filename) {
        String dateFolder = LocalDate.now(ZoneOffset.UTC).format(DateTimeFormatter.BASIC_ISO_DATE);
        String safePrefix = trimSlashes(pathPrefix);
        String safeFilename = sanitizeFilename(filename);
        String key = dateFolder + "/" + fileId + "_" + safeFilename;
        return StringUtils.hasText(safePrefix) ? safePrefix + "/" + key : key;
    }

    private String resolvePutUrl(StorageConfig config, String key) {
        String endpoint = trimTrailingSlash(config.endpoint());
        if (isTencentCosBucketEndpoint(endpoint)) {
            return endpoint + "/" + urlPath(key);
        }
        if (config.forcePathStyle()) {
            return endpoint + "/" + urlPath(config.bucket()) + "/" + urlPath(key);
        }

        URI endpointUri = URI.create(endpoint);
        String scheme = endpointUri.getScheme();
        String host = endpointUri.getHost();
        int port = endpointUri.getPort();
        String authority = config.bucket() + "." + host + (port >= 0 ? ":" + port : "");
        return scheme + "://" + authority + "/" + urlPath(key);
    }

    private String resolvePublicUrl(StorageConfig config, String key) {
        String base = StringUtils.hasText(config.publicBaseUrl())
                ? config.publicBaseUrl()
                : isTencentCosBucketEndpoint(config.endpoint())
                ? trimTrailingSlash(config.endpoint())
                : (trimTrailingSlash(config.endpoint()) + "/" + urlPath(config.bucket()));
        return trimTrailingSlash(base) + "/" + urlPath(key);
    }

    private boolean isTencentCosBucketEndpoint(String endpoint) {
        if (!StringUtils.hasText(endpoint)) {
            return false;
        }
        try {
            URI uri = URI.create(trimTrailingSlash(endpoint));
            String host = uri.getHost();
            return host != null
                    && host.endsWith(".myqcloud.com")
                    && host.contains(".cos.")
                    && host.matches("^[A-Za-z0-9][A-Za-z0-9-]*-[0-9]+\\.cos\\..+\\.myqcloud\\.com$");
        } catch (Exception ignored) {
            return false;
        }
    }

    private String urlPath(String value) {
        return List.of(value.split("/"))
                .stream()
                .map(part -> URLEncoder.encode(part, StandardCharsets.UTF_8).replace("+", "%20"))
                .reduce((left, right) -> left + "/" + right)
                .orElse("");
    }

    private String sanitizeFilename(String filename) {
        String safe = StringUtils.hasText(filename) ? filename : "upload.bin";
        safe = safe.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return StringUtils.hasText(safe) ? safe : "upload.bin";
    }

    private String trimTrailingSlash(String value) {
        String result = value == null ? "" : value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private String trimSlashes(String value) {
        String result = value == null ? "" : value.trim();
        while (result.startsWith("/")) {
            result = result.substring(1);
        }
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private String normalizeContentType(String contentType) {
        return StringUtils.hasText(contentType) ? contentType : "application/octet-stream";
    }

    private String bodyExcerpt(String body) {
        if (!StringUtils.hasText(body)) {
            return "";
        }
        String normalized = body.replaceAll("\\s+", " ").trim();
        return ": " + (normalized.length() > 500 ? normalized.substring(0, 500) + "..." : normalized);
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return StringUtils.hasText(current.getMessage()) ? current.getMessage() : current.getClass().getSimpleName();
    }

    public record UploadResult(String objectKey, String publicUrl) {
    }

    private record SignedHeaders(String amzDate, String payloadHash, String authorization) {
    }

    private record StorageConfig(
            boolean enabled,
            String endpoint,
            String region,
            String bucket,
            String accessKey,
            String secretKey,
            String publicBaseUrl,
            String pathPrefix,
            boolean forcePathStyle
    ) {
        static StorageConfig from(Map<String, Object> map) {
            Map<String, Object> config = map == null ? new LinkedHashMap<>() : map;
            return new StorageConfig(
                    Boolean.TRUE.equals(config.get("enabled")),
                    stringValue(config, "endpoint"),
                    defaultString(stringValue(config, "region"), "us-east-1"),
                    stringValue(config, "bucket"),
                    stringValue(config, "access_key"),
                    stringValue(config, "secret_key"),
                    stringValue(config, "public_base_url"),
                    stringValue(config, "path_prefix"),
                    Boolean.TRUE.equals(config.get("force_path_style"))
            );
        }

        void validate() {
            if (!StringUtils.hasText(endpoint) || !StringUtils.hasText(bucket)
                    || !StringUtils.hasText(accessKey) || !StringUtils.hasText(secretKey)) {
                throw new BusinessException("对象存储配置不完整，请填写 Endpoint、Bucket、Access Key 和 Secret Key");
            }
            if (!forcePathStyle && bucket.contains(".") && !isTencentCosBucketEndpointValue(endpoint)) {
                throw new BusinessException("对象存储 Bucket 含有点号，虚拟主机风格会导致 HTTPS 证书域名不匹配；请开启 Path Style，或改用不含点号的 Bucket/上传域名");
            }
        }

        private static boolean isTencentCosBucketEndpointValue(String endpoint) {
            try {
                URI uri = URI.create(endpoint == null ? "" : endpoint.trim());
                String host = uri.getHost();
                return host != null
                        && host.endsWith(".myqcloud.com")
                        && host.contains(".cos.")
                        && host.matches("^[A-Za-z0-9][A-Za-z0-9-]*-[0-9]+\\.cos\\..+\\.myqcloud\\.com$");
            } catch (Exception ignored) {
                return false;
            }
        }

        private static String stringValue(Map<String, Object> map, String key) {
            Object value = map.get(key);
            return value == null ? "" : String.valueOf(value).trim();
        }

        private static String defaultString(String value, String fallback) {
            return StringUtils.hasText(value) ? value : fallback;
        }
    }
}
