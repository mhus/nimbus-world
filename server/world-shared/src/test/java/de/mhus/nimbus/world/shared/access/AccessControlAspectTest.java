package de.mhus.nimbus.world.shared.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.user.SectorRoles;
import de.mhus.nimbus.shared.user.WorldRoles;
import de.mhus.nimbus.world.shared.region.RRegionService;
import de.mhus.nimbus.world.shared.sector.RUserService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.Set;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

class AccessControlAspectTest {

    private static final String PUBLIC_ASSET = "/control/worlds/ymir:Mist/assets/rp:textures/x.png";

    private final RUserService userService = mock(RUserService.class);
    private final EditorWorldAccessService editorAccess = mock(EditorWorldAccessService.class);
    private final AccessControlAspect aspect = new AccessControlAspect(
            new AccessValidator(userService, mock(WWorldService.class), editorAccess, mock(RRegionService.class)));

    static class Endpoints {
        @RequireWorldRole(WorldRoles.EDITOR)
        public void editor() {}

        @RequireUniverse
        public void universe() {}
    }

    @BeforeEach
    void setUp() {
        lenient().when(userService.getRoles(any())).thenReturn(Set.of());
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void everybodyReadsPublicAssets() throws Throwable {
        assertThat(call("editor", "GET", PUBLIC_ASSET, "hero")).isEqualTo("done");
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "DELETE"})
    void changingPublicAssetsNeedsTheRole(String method) {
        assertDenied("editor", method, PUBLIC_ASSET, "hero");
    }

    @Test
    void editorsChangePublicAssets() throws Throwable {
        when(editorAccess.hasWorldAccess("hero", "ymir:Mist")).thenReturn(true);

        assertThat(call("editor", "DELETE", PUBLIC_ASSET, "hero")).isEqualTo("done");
    }

    @Test
    void worldIdsMayBeEncoded() throws Throwable {
        when(editorAccess.hasWorldAccess("hero", "ymir:Mist")).thenReturn(true);

        assertThat(call("editor", "POST", "/control/worlds/ymir%3AMist/settings", "hero"))
                .isEqualTo("done");
    }

    @Test
    void anAssetPathInsideAnotherPathIsNotPublic() {
        assertDenied("editor", "GET", "/control/worlds/ymir:Mist/settings/assets/p:x", "hero");
    }

    @Test
    void theFirstWorldInThePathCounts() {
        lenient().when(editorAccess.hasWorldAccess("hero", "ymir:Mine")).thenReturn(true);

        assertDenied("editor", "DELETE", "/control/worlds/ymir:Mist/assets/textures/world/ymir:Mine/x.png", "hero");
        assertDenied("editor", "DELETE", "/control/%77orlds/ymir:Mist/assets/textures/world/ymir:Mine/x.png", "hero");
    }

    @Test
    void onlyTheUniverseServerGetsIn() throws Throwable {
        String uri = "/control/universe/agentLogin";
        when(userService.getRoles("admin")).thenReturn(Set.of(SectorRoles.ADMIN));

        assertThat(call("universe", "POST", uri, "universe:sector")).isEqualTo("done");
        assertDenied("universe", "POST", uri, "hero");
        assertDenied("universe", "POST", uri, "admin");
    }

    private void assertDenied(String endpoint, String method, String uri, String userId) {
        assertThatThrownBy(() -> call(endpoint, method, uri, userId))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("403");
    }

    private Object call(String endpoint, String method, String uri, String userId) throws Throwable {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setAttribute(AccessFilterBase.ATTR_IS_AUTHENTICATED, true);
        request.setAttribute(AccessFilterBase.ATTR_USER_ID, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        MethodSignature signature = mock(MethodSignature.class);
        when(signature.getMethod()).thenReturn(Endpoints.class.getMethod(endpoint));
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getSignature()).thenReturn(signature);
        lenient().when(joinPoint.proceed()).thenReturn("done");
        return aspect.checkAccess(joinPoint);
    }
}
