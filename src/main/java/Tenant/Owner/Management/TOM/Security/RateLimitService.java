package Tenant.Owner.Management.TOM.Security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Service;

import Tenant.Owner.Management.TOM.Exceptions.RateLimitExceededException;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;

@Service
public class RateLimitService {
    private static final int MAX_TRACKED_KEYS = 10_000;
    private static final int MAX_RAW_KEY_PART_LENGTH = 64;
    private static final int TENANT_SEARCH_PER_MINUTE = 20;
    private static final int LEASE_CREATION_PER_MINUTE = 10;
    private static final int RENT_GENERATION_PER_MINUTE = 10;
    private static final int LOGIN_PER_IP_PER_MINUTE = 20;
    private static final int LOGIN_PER_EMAIL_PER_MINUTE = 10;
    private static final int REGISTER_PER_IP_PER_MINUTE = 30;
    private static final int REGISTER_PER_EMAIL_PER_MINUTE = 5;
    private static final int PASSWORD_CHANGE_PER_WINDOW = 5;
    private static final int COMMENT_CREATION_PER_MINUTE = 30;
    private static final int MAINTENANCE_REQUEST_PER_WINDOW = 15;
    private static final int NOTICE_CREATION_PER_WINDOW = 20;
    private static final int SWITCH_ROLE_PER_MINUTE = 30;
    private static final int ACTIVATE_ROLE_PER_HOUR = 5;

    private final Map<String, Bucket> buckets = Collections.synchronizedMap(
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Bucket> eldest) {
                    if (size() <= MAX_TRACKED_KEYS) {
                        return false;
                    }
                    // Prevent attackers from flushing out active penalty buckets with dummy keys
                    return eldest.getValue().getAvailableTokens() > 0 || size() > MAX_TRACKED_KEYS * 2;
                }
            });

    public void consumeTenantSearch(Long ownerId) {
        consumeLimit("tenant-search:" + ownerId, TENANT_SEARCH_PER_MINUTE, Duration.ofMinutes(1),
                "Too many tenant searches. Please wait a minute and try again.");
    }

    public void consumeLeaseCreation(Long ownerId) {
        consumeLimit("lease-create:" + ownerId, LEASE_CREATION_PER_MINUTE, Duration.ofMinutes(1),
                "Too many lease creation attempts. Please wait a minute and try again.");
    }

    public void consumeRentGeneration(Long ownerId) {
        consumeLimit("rent-generate:" + ownerId, RENT_GENERATION_PER_MINUTE, Duration.ofMinutes(1),
                "Too many rent generation requests. Please wait a minute and try again.");
    }

    public void consumeLoginAttempt(String clientIp, String normalizedEmail) {
        consumeLimit("login-ip:" + boundedIpKeyPart(clientIp), LOGIN_PER_IP_PER_MINUTE, Duration.ofMinutes(1),
                "Too many login attempts from this address. Please wait and try again.");

        if (normalizedEmail != null && !normalizedEmail.isBlank()) {
            consumeLimit("login-email:" + sha256Hex(normalizedEmail), LOGIN_PER_EMAIL_PER_MINUTE, Duration.ofMinutes(1),
                    "Too many login attempts for this email. Please wait and try again.");
        }
    }

    public void consumeRegisterAttempt(String clientIp, String normalizedEmail) {
        consumeLimit("register-ip:" + boundedIpKeyPart(clientIp), REGISTER_PER_IP_PER_MINUTE, Duration.ofMinutes(1),
                "Too many registration attempts from this address. Please wait and try again.");

        if (normalizedEmail != null && !normalizedEmail.isBlank()) {
            consumeLimit("register-email:" + sha256Hex(normalizedEmail), REGISTER_PER_EMAIL_PER_MINUTE, Duration.ofMinutes(1),
                    "Too many registration attempts for this email. Please wait and try again.");
        }
    }

    public void consumePasswordChange(Long userId) {
        consumeLimit("password-change:" + userId, PASSWORD_CHANGE_PER_WINDOW, Duration.ofMinutes(15),
                "Too many password change attempts. Please wait 15 minutes and try again.");
    }

    public void consumeCommentCreation(Long userId) {
        consumeLimit("comment-create:" + userId, COMMENT_CREATION_PER_MINUTE, Duration.ofMinutes(1),
                "Too many comments submitted. Please wait a minute and try again.");
    }

    public void consumeMaintenanceRequest(Long tenantId) {
        consumeLimit("maintenance-create:" + tenantId, MAINTENANCE_REQUEST_PER_WINDOW, Duration.ofMinutes(10),
                "Too many maintenance requests raised. Please wait a few minutes and try again.");
    }

    public void consumeNoticeCreation(Long ownerId) {
        consumeLimit("notice-create:" + ownerId, NOTICE_CREATION_PER_WINDOW, Duration.ofMinutes(10),
                "Too many notices published. Please wait a few minutes and try again.");
    }

    public void consumeSwitchRole(Long userId) {
        consumeLimit("switch-role:" + userId, SWITCH_ROLE_PER_MINUTE, Duration.ofMinutes(1),
                "Too many workspace switch requests. Please wait a minute and try again.");
    }

    public void consumeActivateRole(Long userId) {
        consumeLimit("activate-role:" + userId, ACTIVATE_ROLE_PER_HOUR, Duration.ofHours(1),
                "Too many role activation attempts. Please wait an hour and try again.");
    }

    private void consumeLimit(String key, long capacity, Duration refillWindow, String errorMessage) {
        Bucket bucket = buckets.computeIfAbsent(key, ignored -> newBucket(capacity, refillWindow));
        if (!bucket.tryConsume(1)) {
            throw new RateLimitExceededException(errorMessage);
        }
    }

    private static String boundedIpKeyPart(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return "unknown";
        }
        return clientIp.length() <= MAX_RAW_KEY_PART_LENGTH ? clientIp : sha256Hex(clientIp);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashBytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private Bucket newBucket(long capacity, Duration refillWindow) {
        return Bucket.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(capacity)
                        .refillGreedy(capacity, refillWindow)
                        .build())
                .build();
    }
}

