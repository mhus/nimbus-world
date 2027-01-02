package de.mhus.nimbus.world.control.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.security.JwtService;
import de.mhus.nimbus.shared.security.KeyType;
import de.mhus.nimbus.shared.service.MetricService;
import de.mhus.nimbus.shared.service.SSettingsService;
import de.mhus.nimbus.world.shared.access.AccessFilterBase;
import de.mhus.nimbus.world.shared.access.AccessSettings;
import de.mhus.nimbus.world.shared.region.RegionSettings;
import de.mhus.nimbus.world.shared.session.WSessionService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Unit tests for the dev-only Bearer authentication of {@link ControlAccessFilter}. */
class ControlAccessFilterTest {

    private final AccessSettings settings = mock(AccessSettings.class);
    private final JwtService jwtService = mock(JwtService.class);
    private final RegionSettings regionSettings = mock(RegionSettings.class);

    private ControlAccessFilter filter(boolean devLoginEnvEnabled) {
        when(regionSettings.getSectorServerId()).thenReturn("sector");
        return new ControlAccessFilter(
                jwtService,
                mock(WSessionService.class),
                settings,
                regionSettings,
                mock(SSettingsService.class),
                mock(MetricService.class, RETURNS_DEEP_STUBS),
                devLoginEnvEnabled);
    }

    private HttpServletRequest request(String authHeader) {
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getHeader("Authorization")).thenReturn(authHeader);
        when(req.getRequestURI()).thenReturn("/control/worlds/x/assets/y");
        return req;
    }

    @Test
    void acceptsCorrectKeyWhenDevLoginEnabled() {
        when(settings.isDevLoginEnabled()).thenReturn(true);
        when(settings.getDevLoginAccessKey()).thenReturn("SECRET-KEY");
        HttpServletRequest req = request("Bearer SECRET-KEY");

        assertThat(filter(true).validateDevLoginBearer(req)).isTrue();
        verify(req).setAttribute(AccessFilterBase.ATTR_IS_AUTHENTICATED, true);
        verify(req).setAttribute(AccessFilterBase.ATTR_DEV_FULL_ACCESS, true);
        verify(req).setAttribute(AccessFilterBase.ATTR_USER_ID, "dev");
    }

    @Test
    void rejectsWrongKey() {
        when(settings.isDevLoginEnabled()).thenReturn(true);
        when(settings.getDevLoginAccessKey()).thenReturn("SECRET-KEY");

        assertThat(filter(true).validateDevLoginBearer(request("Bearer WRONG-KEY")))
                .isFalse();
    }

    @Test
    void rejectsWhenDevLoginDisabledByEnvFlag() {
        // nimbus.devlogin.enabled=false (default) -> off regardless of key / DB toggle
        assertThat(filter(false).validateDevLoginBearer(request("Bearer SECRET-KEY")))
                .isFalse();
    }

    @Test
    void rejectsWhenDevLoginDisabledByDbToggle() {
        when(settings.isDevLoginEnabled()).thenReturn(false);
        assertThat(filter(true).validateDevLoginBearer(request("Bearer SECRET-KEY")))
                .isFalse();
    }

    @Test
    void rejectsWithoutBearerHeader() {
        when(settings.isDevLoginEnabled()).thenReturn(true);
        when(settings.getDevLoginAccessKey()).thenReturn("SECRET-KEY");

        assertThat(filter(true).validateDevLoginBearer(request(null))).isFalse();
        assertThat(filter(true).validateDevLoginBearer(request("SECRET-KEY"))).isFalse(); // no "Bearer " prefix
    }

    @Test
    void rejectsWhenNoKeyConfigured() {
        when(settings.isDevLoginEnabled()).thenReturn(true);
        when(settings.getDevLoginAccessKey()).thenReturn("");

        assertThat(filter(true).validateDevLoginBearer(request("Bearer "))).isFalse();
    }

    @Test
    void playersReachWhatNeedsNoLogin() {
        ControlAccessFilter filter = filter(false);

        assertThat(filter.isPlayerPath("/control/public/teleport-login")).isTrue();
        assertThat(filter.isPlayerPath("/control/player/skills")).isTrue();
        assertThat(filter.isPlayerPath("/control/worlds")).isFalse();
    }

    @Test
    void commandsAreForServers() throws Exception {
        token(
                "user",
                Jwts.claims()
                        .add("agent", true)
                        .add("worldId", "ymir:Mist")
                        .add("userId", "hero")
                        .build());
        token(
                "server",
                Jwts.claims()
                        .add("serverToServer", true)
                        .add("serviceName", "world-life")
                        .build());

        assertThat(call("/control/worlds", new Cookie("sessionToken", "user"), null))
                .isEqualTo(200);
        assertThat(call("/world/world/command/x", new Cookie("sessionToken", "user"), null))
                .isEqualTo(403);
        assertThat(call("/world/world/command/x", null, "Bearer server")).isEqualTo(200);
    }

    @SuppressWarnings("unchecked")
    private void token(String token, Claims claims) {
        Jws<Claims> jws = mock(Jws.class);
        when(jws.getPayload()).thenReturn(claims);
        when(jwtService.validateTokenWithPublicKey(eq(token), eq(KeyType.SECTOR), any()))
                .thenReturn(Optional.of(jws));
    }

    private int call(String uri, Cookie cookie, String authorization) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        if (cookie != null) {
            request.setCookies(cookie);
        }
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter(false).doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }
}
