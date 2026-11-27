package tn.fss.ferforge.common.grid;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tn.fss.ferforge.common.dto.BonusItem;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.SystemItem;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * Reads a grid from JSON and checks it (design F3, failure rows S2): an organizer's broken grid is
 * refused with the exact problem instead of giving judges a form that cannot be filled in.
 *
 * <pre>
 * {"id": "...", "title": "...", "mode": "peer" or "jury",
 *  "criteria": [{"id", "label", "labelFr", "maxTenths", "stepTenths"}, ...],
 *  "bonus": {"maxTenths", "tenthsPerItem", "items": [{"id", "label", "labelFr"}, ...]},
 *  "system": [{"id", "label", "labelFr", "maxTenths"}, ...],
 *  "rules": {"commentWhenExtreme": true or false, "finalComment": true or false}}
 * </pre>
 */
public final class Grids {

    /** Ids are short and plain, because they appear in signed data and in the record. */
    public static final Pattern ID = Pattern.compile("[a-z0-9-]{1,32}");
    public static final int MAX_LABEL = 300;
    public static final int MAX_POINTS_TENTHS = 1000;

    private Grids() {}

    public static Grid parse(String json) {
        return fromMap(CanonicalJson.read(json));
    }

    @SuppressWarnings("unchecked")
    public static Grid fromMap(Map<String, Object> map) {
        String id = id(map.get("id"), "grid id");
        String title = text(map.get("title"), "grid title");
        Object mode = map.get("mode");
        if (!Grid.PEER.equals(mode) && !Grid.JURY.equals(mode)) {
            throw problem("mode must be \"peer\" or \"jury\"");
        }
        Set<String> ids = new HashSet<>();
        List<Criterion> criteria = new ArrayList<>();
        for (Map<String, Object> c : list(map.get("criteria"), "criteria")) {
            String cid = unique(ids, id(c.get("id"), "criterion id"));
            int max = points(c.get("maxTenths"), "maximum of " + cid);
            int step = points(c.get("stepTenths"), "step of " + cid);
            if (max % step != 0) {
                throw problem("the step of " + cid + " does not divide its maximum");
            }
            criteria.add(new Criterion(cid, text(c.get("label"), "label of " + cid), text(c.get("labelFr"), "original label of " + cid),
                    max, step));
        }
        if (criteria.isEmpty()) {
            throw problem("a grid needs at least one criterion");
        }
        Map<String, Object> bonus = map.get("bonus") == null ? Map.of() : (Map<String, Object>) map.get("bonus");
        List<BonusItem> bonusItems = new ArrayList<>();
        for (Map<String, Object> b : bonus.containsKey("items") ? list(bonus.get("items"), "bonus items") : List.<Map<String, Object>>of()) {
            String bid = unique(ids, id(b.get("id"), "bonus id"));
            bonusItems.add(new BonusItem(bid, text(b.get("label"), "label of " + bid), text(b.get("labelFr"), "original label of " + bid)));
        }
        int bonusMax = bonusItems.isEmpty() ? 0 : points(bonus.get("maxTenths"), "bonus maximum");
        int bonusPerItem = bonusItems.isEmpty() ? 0 : points(bonus.get("tenthsPerItem"), "points per bonus box");
        List<SystemItem> systemItems = new ArrayList<>();
        for (Map<String, Object> s : map.get("system") == null ? List.<Map<String, Object>>of() : list(map.get("system"), "system points")) {
            String sid = unique(ids, id(s.get("id"), "system id"));
            systemItems.add(new SystemItem(sid, text(s.get("label"), "label of " + sid), text(s.get("labelFr"), "original label of " + sid),
                    points(s.get("maxTenths"), "maximum of " + sid)));
        }
        Map<String, Object> rules = map.get("rules") == null ? Map.of() : (Map<String, Object>) map.get("rules");
        return new Grid(id, title, (String) mode, criteria, bonusItems, bonusMax, bonusPerItem, systemItems,
                Boolean.TRUE.equals(rules.get("commentWhenExtreme")), Boolean.TRUE.equals(rules.get("finalComment")));
    }

    /** The grid as the JSON map that goes into the record; {@link #fromMap} reads it back unchanged. */
    public static Map<String, Object> toMap(Grid grid) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", grid.id());
        map.put("title", grid.title());
        map.put("mode", grid.mode());
        map.put("criteria", grid.criteria().stream().map(c -> Map.of("id", c.id(), "label", c.label(), "labelFr", c.labelFr(),
                "maxTenths", c.maxTenths(), "stepTenths", c.stepTenths())).toList());
        map.put("bonus", Map.of("maxTenths", grid.bonusMaxTenths(), "tenthsPerItem", grid.bonusTenthsPerItem(),
                "items", grid.bonusItems().stream().map(b -> Map.of("id", b.id(), "label", b.label(), "labelFr", b.labelFr())).toList()));
        map.put("system", grid.systemItems().stream().map(s -> Map.of("id", s.id(), "label", s.label(), "labelFr", s.labelFr(),
                "maxTenths", s.maxTenths())).toList());
        map.put("rules", Map.of("commentWhenExtreme", grid.commentWhenExtreme(), "finalComment", grid.finalCommentRequired()));
        return map;
    }

    private static IllegalArgumentException problem(String what) {
        return new IllegalArgumentException("grid: " + what);
    }

    private static String id(Object value, String what) {
        if (!(value instanceof String s) || !ID.matcher(s).matches()) {
            throw problem(what + " must be 1 to 32 lowercase letters, digits or -");
        }
        return s;
    }

    private static String unique(Set<String> ids, String id) {
        if (!ids.add(id)) {
            throw problem("the id " + id + " is used twice");
        }
        return id;
    }

    private static String text(Object value, String what) {
        if (!(value instanceof String s) || s.isBlank() || s.length() > MAX_LABEL) {
            throw problem(what + " must be a text of 1 to " + MAX_LABEL + " characters");
        }
        return s;
    }

    private static int points(Object value, String what) {
        if (!(value instanceof Integer n) || n <= 0 || n > MAX_POINTS_TENTHS) {
            throw problem(what + " must be a whole number of tenths from 1 to " + MAX_POINTS_TENTHS);
        }
        return n;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value, String what) {
        if (!(value instanceof List<?> items) || !items.stream().allMatch(i -> i instanceof Map)) {
            throw problem(what + " must be a list of objects");
        }
        return (List<Map<String, Object>>) value;
    }
}
