package de.mhus.nimbus.world.control.dialog.effects;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.dialog.DialogContext;
import de.mhus.nimbus.world.shared.client.WorldClientService;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.session.WSession;
import de.mhus.nimbus.world.shared.session.WSessionService;
import de.mhus.nimbus.world.shared.world.WItem;
import de.mhus.nimbus.world.shared.world.WItemService;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * A dialog has put something into the backpack or taken it out: shows it to the player, like a collected item, and lets
 * the player server read the backpack again.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class ItemNotifier {

    private static final String NOTIFICATION_ITEM = "3";

    private final WItemService itemService;
    private final SessionCommandService sessionCommandService;
    private final WSessionService sessionService;
    private final WorldClientService worldClientService;

    /** @param change number of items, negative if they were taken */
    void notifyChange(DialogContext ctx, String itemId, int change) {
        reloadBackpack(ctx);
        showChange(ctx, itemId, change);
    }

    private void reloadBackpack(DialogContext ctx) {
        String playerUrl = StringUtils.isBlank(ctx.getSessionId())
                ? null
                : sessionService
                        .getWithPlayerUrl(ctx.getSessionId())
                        .map(WSession::getPlayerUrl)
                        .orElse(null);
        if (StringUtils.isBlank(playerUrl)) {
            log.warn("No player server known, its backpack is outdated: playerId={}", ctx.getPlayerId());
            return;
        }
        worldClientService.sendPlayerCommand(
                ctx.getWorldId(), ctx.getSessionId(), playerUrl, "BackpackModified", List.of(), null);
    }

    private void showChange(DialogContext ctx, String itemId, int change) {
        var item = WorldId.of(ctx.getWorldId())
                .flatMap(worldId -> itemService.findByItemId(worldId, itemId))
                .map(WItem::getPublicData);
        String title = item.map(data -> data.getTitle())
                .filter(StringUtils::isNotBlank)
                .orElse(itemId);

        List<String> args = new ArrayList<>();
        args.add(NOTIFICATION_ITEM);
        args.add("");
        args.add((change < 0 ? "- " : "+ ") + Math.abs(change) + " " + title);
        item.map(data -> data.getTexture()).filter(StringUtils::isNotBlank).ifPresent(args::add);
        sessionCommandService.sendToPlayer(ctx.getPlayerId(), "notification", args);
    }
}
