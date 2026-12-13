package Tenant.Owner.Management.TOM.Security;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.stereotype.Service;

import Tenant.Owner.Management.TOM.Entity.User;

@Service
public class JwtTokenService {
    private final JwtEncoder jwtEncoder;
    private final long expirationSeconds;
    private final Clock clock;

    public JwtTokenService(JwtEncoder jwtEncoder,
            @Value("${app.security.jwt.expiration-seconds:86400}") long expirationSeconds,
            Clock clock) {
        this.jwtEncoder = jwtEncoder;
        this.expirationSeconds = expirationSeconds;
        this.clock = clock;
    }

    public String createToken(User user) {
        return createToken(user, null);
    }

    public String createToken(User user, Instant maxExpiresAt) {
        Instant issuedAt = Instant.now(clock);
        Instant defaultExpiresAt = issuedAt.plusSeconds(expirationSeconds);
        Instant expiresAt = resolveExpiresAt(issuedAt, defaultExpiresAt, maxExpiresAt);
        List<String> roleList = user.getRoles() != null && !user.getRoles().isEmpty()
                ? user.getRoles().stream().map(Enum::name).sorted().toList()
                : user.getRole() != null ? List.of(user.getRole().name()) : List.of();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("tom-api")
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .subject(user.getId().toString())
                .claim("role", user.getRole().name())
                .claim("roles", roleList)
                .claim("email", user.getEmail())
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private Instant resolveExpiresAt(Instant issuedAt, Instant defaultExpiresAt, Instant maxExpiresAt) {
        if (maxExpiresAt == null) {
            return defaultExpiresAt;
        }
        if (!maxExpiresAt.isAfter(issuedAt)) {
            throw new BadCredentialsException("Access token has expired");
        }
        return maxExpiresAt.isBefore(defaultExpiresAt) ? maxExpiresAt : defaultExpiresAt;
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }
}