package de.mhus.nimbus.world.generator.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.security.JwtService;
import de.mhus.nimbus.shared.security.KeyType;
import de.mhus.nimbus.shared.service.MetricService;
import de.mhus.nimbus.shared.service.SSettingsService;
import de.mhus.nimbus.shared.settings.SettingString;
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
import org.springframework.test.util.ReflectionTestUtils;

class GeneratorAccessFilterTest {

    private static final String COMMAND = "/world/world/command/x";

    private final JwtService jwtService = mock(JwtService.class);
    private final AccessSettings settings = mock(AccessSettings.class);
    private final SSettingsService settingsService = mock(SSettingsService.class);
    private final SettingString mcpToken = mock(SettingString.class);
    private GeneratorAccessFilter filter;

    @BeforeEach
    void setUp() {
        RegionSettings regionSettings = mock(RegionSettings.class);
        when(regionSettings.getSectorServerId()).thenReturn("sector");
        when(settingsService.getString("mcp.token", "")).thenReturn(mcpToken);
        when(mcpToken.get()).thenReturn("mcp-token");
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
                        .add("serviceName", "world-control")
                        .build());
        filter = new GeneratorAccessFilter(
                jwtService,
                mock(WSessionService.class),
                settings,
                regionSettings,
                settingsService,
                mock(MetricService.class, RETURNS_DEEP_STUBS));
        ReflectionTestUtils.invokeMethod(filter, "init");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/mcp", "/mcp/", "/mcp/x", "/sse", "/%6dcp", "/mcp;x=y", "/s%73e"})
    void toolsNeedTheirToken(String uri) throws Exception {
        assertThat(call(uri, null, null)).isEqualTo(401);
        assertThat(call(uri, null, "user")).isEqualTo(401);
        assertThat(call(uri, "wrong", null)).isEqualTo(401);
        assertThat(call(uri, "mcp-token", null)).isEqualTo(200);
    }

    @Test
    void toolsAreClosedWithoutConfiguredToken() throws Exception {
        when(mcpToken.get()).thenReturn("");

        assertThat(call("/mcp", "", null)).isEqualTo(401);
    }

    @Test
    void toolsAreOpenDuringDevelopment() throws Exception {
        ReflectionTestUtils.setField(filter, "devLoginEnvEnabled", true);
        when(settings.isDevLoginEnabled()).thenReturn(true);

        assertThat(call("/mcp", null, null)).isEqualTo(200);
        assertThat(call(COMMAND, null, null)).isEqualTo(401);
    }

    @Test
    void commandsAreForServers() throws Exception {
        assertThat(call(COMMAND, null, null)).isEqualTo(401);
        assertThat(call(COMMAND, null, "user")).isEqualTo(401);
        assertThat(call(COMMAND, "mcp-token", null)).isEqualTo(401);
        assertThat(call(COMMAND, "server", null)).isEqualTo(200);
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
