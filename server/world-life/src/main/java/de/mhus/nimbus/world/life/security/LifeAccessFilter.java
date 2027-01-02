package de.mhus.nimbus.world.life.security;

import de.mhus.nimbus.shared.security.JwtService;
import de.mhus.nimbus.shared.service.MetricService;
import de.mhus.nimbus.world.shared.access.AccessFilterBase;
import de.mhus.nimbus.world.shared.access.AccessSettings;
import de.mhus.nimbus.world.shared.region.RegionSettings;
import de.mhus.nimbus.world.shared.session.WSessionService;
import org.springframework.stereotype.Component;

/**
 * Access filter for world-life service. All endpoints are only for the other servers, they present their world token
 * as {@code Authorization: Bearer <token>}. Users have no access with their session.
 */
@Component
public class LifeAccessFilter extends AccessFilterBase {

    private final AccessSettings accessSettings;

    public LifeAccessFilter(
            JwtService jwtService,
            WSessionService sessionService,
            AccessSettings accessSettings,
            RegionSettings regionSettings,
            MetricService metricService) {
        super(jwtService, sessionService, regionSettings, metricService);
        this.accessSettings = accessSettings;
    }

    @Override
    protected boolean shouldRequireAuthentication(String requestUri, String method) {
        return true;
    }

    @Override
    protected boolean isClaimsAcceptable(SessionTokenClaims claims) {
        // There is nothing here for users, they work with world-control and world-player
        return false;
    }

    @Override
    protected String getLoginUrl() {
        return accessSettings.getLoginUrl();
    }
}
