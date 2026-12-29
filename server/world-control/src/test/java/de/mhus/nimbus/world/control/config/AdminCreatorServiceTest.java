package de.mhus.nimbus.world.control.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.service.SSettingsService;
import de.mhus.nimbus.shared.settings.SettingBoolean;
import de.mhus.nimbus.shared.settings.SettingString;
import de.mhus.nimbus.shared.user.SectorRoles;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.region.RRegionService;
import de.mhus.nimbus.world.shared.sector.RUser;
import de.mhus.nimbus.world.shared.sector.RUserService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AdminCreatorServiceTest {

    @Mock
    private SSettingsService settingsService;

    @Mock
    private RRegionService regionService;

    @Mock
    private RUserService userService;

    @Mock
    private RCharacterService characterService;

    @Mock
    private WWorldService worldService;

    @Mock
    private WorldRedisLockService lockService;

    private AdminCreatorService service;

    @BeforeEach
    void setUp() {
        SettingBoolean enabled = mock(SettingBoolean.class);
        SettingString name = mock(SettingString.class);
        lenient().when(enabled.get()).thenReturn(true);
        lenient().when(name.get()).thenReturn("admin");
        when(settingsService.getBoolean(anyString(), anyBoolean())).thenReturn(enabled);
        when(settingsService.getString(anyString(), anyString())).thenReturn(name);
        service = new AdminCreatorService(
                settingsService, regionService, userService, characterService, worldService, lockService);
        service.init();
    }

    @Test
    void checksTheAdminWhileItHoldsTheLock() {
        RUser user = new RUser();
        user.addSectorRole(SectorRoles.ADMIN);
        when(lockService.acquireGenericLock(anyString(), any())).thenReturn("token");
        when(userService.getByUsername("admin")).thenReturn(Optional.of(user));

        service.createAdminUser();

        verify(regionService).listAll();
        verify(worldService).findAll();
        verify(lockService).releaseGenericLock(anyString(), eq("token"));
    }

    @Test
    void leavesTheCheckToTheInstanceWithTheLock() {
        when(lockService.acquireGenericLock(anyString(), any())).thenReturn(null);

        service.createAdminUser();

        verifyNoInteractions(userService, regionService, characterService, worldService);
        verify(lockService, never()).releaseGenericLock(any(), any());
    }

    @Test
    void releasesTheLockIfTheCheckFails() {
        when(lockService.acquireGenericLock(anyString(), any())).thenReturn("token");
        when(userService.getByUsername("admin")).thenThrow(new IllegalStateException("no database"));

        assertThatThrownBy(() -> service.createAdminUser()).hasMessage("no database");

        verify(lockService).releaseGenericLock(anyString(), eq("token"));
    }
}
