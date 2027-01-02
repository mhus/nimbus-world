package de.mhus.nimbus.world.life.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.security.JwtService;
import de.mhus.nimbus.shared.security.KeyType;
import de.mhus.nimbus.shared.service.MetricService;
import de.mhus.nimbus.world.shared.access.AccessSettings;
import de.mhus.nimbus.world.shared.region.RegionSettings;
import de.mhus.nimbus.world.shared.session.WSessionService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.http.Cookie;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class LifeAccessFilterTest {

    private final JwtService jwtService = mock(JwtService.class);
    private LifeAccessFilter filter;

    @BeforeEach
    void setUp() {
        RegionSettings regionSettings = mock(RegionSettings.class);
        when(regionSettings.getSectorServerId()).thenReturn("sector");
        when(jwtService.validateTokenWithPublicKey(any(), eq(KeyType.SECTOR), any()))
                .thenReturn(Optional.empty());
        token(
                "user",
                Jwts.claims()
                        .add("agent", true)
                        .add("worldId", "ymir:Mist")
                        .add("userId", "hero")
                        .add("role", "EDITOR")
                        .build());
        token(
                "server",
                Jwts.claims()
                        .add("serverToServer", true)
                        .add("serviceName", "world-player")
                        .build());
        filter = new LifeAccessFilter(
                jwtService,
                mock(WSessionService.class),
                mock(AccessSettings.class),
                regionSettings,
                mock(MetricService.class, RETURNS_DEEP_STUBS));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/life/logic/event", "/life/logic/metrics", "/world/world/command/x", "/other"})
    void everythingIsForServers(String uri) throws Exception {
        assertThat(call(uri, null, null)).isEqualTo(401);
        assertThat(call(uri, null, "user")).isEqualTo(401);
        assertThat(call(uri, "user", null)).isEqualTo(401);
        assertThat(call(uri, "wrong", null)).isEqualTo(401);
        assertThat(call(uri, "server", null)).isEqualTo(200);
    }

    @Test
    void healthIsOpen() throws Exception {
        assertThat(call("/actuator/health", null, null)).isEqualTo(200);
    }

    @SuppressWarnings("unchecked")
    private void token(String token, Claims claims) {
        Jws<Claims> jws = mock(Jws.class);
        when(jws.getPayload()).thenReturn(claims);
        when(jwtService.validateTokenWithPublicKey(eq(token), eq(KeyType.SECTOR), any()))
                .thenReturn(Optional.of(jws));
    }

    private int call(String uri, String bearer, String session) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        if (bearer != null) {
            request.addHeader("Authorization", "Bearer " + bearer);
        }
        if (session != null) {
            request.setCookies(new Cookie("sessionToken", session));
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }
}
