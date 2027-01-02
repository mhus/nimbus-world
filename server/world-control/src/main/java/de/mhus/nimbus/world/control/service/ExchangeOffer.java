package de.mhus.nimbus.world.control.service;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.Builder;
import org.apache.commons.lang3.StringUtils;

/**
 * What one of two players wants and gives in an exchange. Every change of the terms gets a new id, and a player accepts
 * exactly the offer with the id that was shown. So nobody can change the own terms after the partner has accepted.
 *
 * @param offerId         identifies the terms, empty as long as the player has offered nothing
 * @param items           what the player wants from the partner, amount by item id
 * @param silver          what the player gives
 * @param gold            what the player gives
 * @param accepted        whether the player has accepted
 * @param acceptedOfferId the offer of the partner that was accepted
 */
@Builder(toBuilder = true)
public record ExchangeOffer(
        String offerId,
        Map<String, Integer> items,
        int silver,
        int gold,
        String message,
        boolean accepted,
        String acceptedOfferId) {

    public record SelectedItem(String itemId, int amount) {}

    private static final String OFFER_ID = "offerId";
    private static final String SELECTED_ITEMS = "selectedItems";
    private static final String SILVER = "silverOffer";
    private static final String GOLD = "goldOffer";
    private static final String MESSAGE = "message";
    private static final String ACCEPTED = "accepted";
    private static final String ACCEPTED_OFFER_ID = "acceptedOfferId";

    /**
     * The offer with new terms. It keeps its id if they are the same, the message is none of them.
     *
     * @throws IllegalArgumentException if an amount is not possible
     */
    public ExchangeOffer withTerms(List<SelectedItem> selected, int newSilver, int newGold, String newMessage) {
        if (newSilver < 0 || newGold < 0) throw new IllegalArgumentException("Offers must be non-negative");
        Map<String, Integer> newItems = new LinkedHashMap<>();
        for (SelectedItem item : selected == null ? List.<SelectedItem>of() : selected) {
            if (StringUtils.isBlank(item.itemId()) || item.amount() <= 0) {
                throw new IllegalArgumentException("Item amount must be > 0");
            }
            long total = (long) newItems.getOrDefault(item.itemId(), 0) + item.amount();
            if (total > Integer.MAX_VALUE) throw new IllegalArgumentException("Item amount is too large");
            newItems.put(item.itemId(), (int) total);
        }
        boolean same = !offerId.isEmpty() && newSilver == silver && newGold == gold && newItems.equals(items);
        return toBuilder()
                .offerId(same ? offerId : UUID.randomUUID().toString())
                .items(newItems)
                .silver(newSilver)
                .gold(newGold)
                .message(newMessage)
                .accepted(false)
                .acceptedOfferId("")
                .build();
    }

    public ExchangeOffer accepting(String partnerOfferId) {
        return toBuilder().accepted(true).acceptedOfferId(partnerOfferId).build();
    }

    /** Whether the player has accepted exactly this offer of the partner. */
    public boolean accepts(ExchangeOffer partner) {
        return accepted && partner.offerId.equals(acceptedOfferId);
    }

    public List<SelectedItem> selectedItems() {
        return items.entrySet().stream()
                .map(entry -> new SelectedItem(entry.getKey(), entry.getValue()))
                .toList();
    }

    public Map<String, Object> toLeaseData() {
        Map<String, Object> data = new HashMap<>();
        data.put(OFFER_ID, offerId);
        data.put(SELECTED_ITEMS, selectedItems());
        data.put(SILVER, silver);
        data.put(GOLD, gold);
        data.put(MESSAGE, message);
        data.put(ACCEPTED, accepted);
        data.put(ACCEPTED_OFFER_ID, acceptedOfferId);
        return data;
    }

    public static ExchangeOffer fromLeaseData(Map<String, Object> data) {
        return ExchangeOffer.builder()
                .offerId(toText(data.get(OFFER_ID)))
                .items(toItems(data.get(SELECTED_ITEMS)))
                .silver(toInt(data.get(SILVER)))
                .gold(toInt(data.get(GOLD)))
                .message(toText(data.get(MESSAGE)))
                .accepted(Boolean.parseBoolean(toText(data.get(ACCEPTED))))
                .acceptedOfferId(toText(data.get(ACCEPTED_OFFER_ID)))
                .build();
    }

    private static Map<String, Integer> toItems(Object value) {
        Map<String, Integer> items = new LinkedHashMap<>();
        if (!(value instanceof List<?> list)) return items;
        for (Object entry : list) {
            if (entry instanceof SelectedItem item) {
                items.merge(item.itemId(), item.amount(), Integer::sum);
            } else if (entry instanceof Map<?, ?> item && item.get("itemId") != null) {
                items.merge(toText(item.get("itemId")), toInt(item.get("amount")), Integer::sum);
            }
        }
        return items;
    }

    private static String toText(Object value) {
        return value == null ? "" : value.toString();
    }

    private static int toInt(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }
}
