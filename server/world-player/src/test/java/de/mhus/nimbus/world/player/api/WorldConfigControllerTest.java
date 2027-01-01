package de.mhus.nimbus.world.player.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.config.ServerSettings;
import de.mhus.nimbus.world.shared.access.AccessValidator;
import de.mhus.nimbus.world.shared.world.SplashScreen;
import de.mhus.nimbus.world.shared.world.SplashScreenService;
import de.mhus.nimbus.world.shared.world.WEpochMeta;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldInstance;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;

@ExtendWith(MockitoExtension.class)
class WorldConfigControllerTest {

    private static final String INSTANCE = "ymir:Mist::abc";

    @Mock
    private AccessValidator accessUtil;

    @Mock
    private WWorldService worldService;

    @Mock
    private WWorldInstanceService worldInstanceService;

    @Mock
    private ServerSettings serverSettings;

    @Mock
    private SplashScreenService splashScreenService;

    @Mock
    private Environment env;

    @Mock
    private HttpServletRequest request;

    @InjectMocks
    private WorldConfigController controller;

    @Test
    void worldInfoAfterAChangeOfTheEpochIsComplete() {
        WorldId worldId = WorldId.of(INSTANCE).orElseThrow();
        WWorld world = new WWorld();
        world.setPublicData(new WorldInfo());
        world.setEpoches(List.of(
                WEpochMeta.builder().epoch(0).worldStatus("peace").build(),
                WEpochMeta.builder().epoch(1).worldStatus("war").build()));
        when(accessUtil.getWorldId(request)).thenReturn(Optional.of(worldId));
        when(accessUtil.getPlayerId(request)).thenReturn(PlayerId.of("arn", "arn"));
        when(worldService.getByWorldId(worldId)).thenReturn(Optional.of(world));
        when(worldInstanceService.findByInstanceIdWithValidation(INSTANCE))
                .thenReturn(Optional.of(WWorldInstance.builder().epoch(1).build()));
        when(splashScreenService.resolve(world, 1))
                .thenReturn(new SplashScreen("r:screens/war.png", "r:audio/war.ogg"));
        when(serverSettings.getControlsBaseUrl()).thenReturn("/controls");
        when(env.getActiveProfiles()).thenReturn(new String[0]);

        WorldInfo info = (WorldInfo) controller.getWorldInfo(request).getBody();

        assertThat(info.getWorldId()).isEqualTo(INSTANCE);
        assertThat(info.getEditorUrl()).isEqualTo("/controls/");
        assertThat(info.getStatus()).isEqualTo("war");
        assertThat(info.getSplashScreen()).isEqualTo("r:screens/war.png");
        assertThat(info.getSplashScreenAudio()).isEqualTo("r:audio/war.ogg");
    }
}
