package de.mhus.nimbus.world.shared.world;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.experimental.UtilityClass;
import org.apache.commons.lang3.StringUtils;
import org.springframework.expression.ParseException;
import org.springframework.expression.spel.standard.SpelExpressionParser;

/**
 * State keys in the expressions of the Logic Machine. A key is "package.name". Expressions of a rule may omit the
 * package: "state.name" is the one of the rule.
 */
@UtilityClass
public class LogicStateExpression {

    public static final String DEFAULT_PACKAGE = "default";

    private static final Pattern QUALIFIED = Pattern.compile("state\\.([a-zA-Z_]\\w*)\\.([a-zA-Z_]\\w*)");

    /** Matches "state.xxx" not followed by ".yyy" */
    private static final Pattern UNQUALIFIED = Pattern.compile("state\\.([a-zA-Z_]\\w*)(?![\\w.])");

    /** Package of a rule, the default one if it has none. */
    public static String packageOf(WLogicRule rule) {
        return packageOf(rule.getRulePackage());
    }

    /** The default package for null or blank. */
    public static String packageOf(String rulePackage) {
        return StringUtils.defaultIfBlank(rulePackage, DEFAULT_PACKAGE);
    }

    /** "name" becomes "package.name", a qualified key stays as it is. */
    public static String qualifyKey(String key, String rulePackage) {
        return key.contains(".") ? key : rulePackage + "." + key;
    }

    /** Insert the package into all keys without one, null or blank to keep the expression. */
    public static String qualify(String expression, String rulePackage) {
        if (expression == null || StringUtils.isBlank(rulePackage)) {
            return expression;
        }
        return UNQUALIFIED.matcher(expression).replaceAll("state." + rulePackage + ".$1");
    }

    /** Qualified keys of an expression. */
    public static Set<String> keysOf(String expression, String rulePackage) {
        Set<String> keys = new LinkedHashSet<>();
        if (StringUtils.isBlank(expression)) {
            return keys;
        }
        Matcher matcher = QUALIFIED.matcher(qualify(expression, rulePackage));
        while (matcher.find()) {
            keys.add(matcher.group(1) + "." + matcher.group(2));
        }
        return keys;
    }

    /**
     * Add the keys of a qualified expression that the state does not have yet without a value. Otherwise the
     * expression fails instead of comparing with null.
     *
     * @param state values by package and name
     */
    @SuppressWarnings("unchecked")
    public static void declareKeys(String expression, Map<String, Object> state) {
        for (String key : keysOf(expression, null)) {
            String[] parts = key.split("\\.", 2);
            if (state.get(parts[0]) == null) {
                state.put(parts[0], new HashMap<>());
            }
            if (state.get(parts[0]) instanceof Map<?, ?> values) {
                ((Map<String, Object>) values).putIfAbsent(parts[1], null);
            }
        }
    }

    /** Value of a state from its text: true, false, null, a number or the text itself. */
    public static Object parseValue(String text) {
        if (text == null || "null".equals(text)) return null;
        if ("true".equalsIgnoreCase(text)) return true;
        if ("false".equalsIgnoreCase(text)) return false;
        try {
            if (text.contains(".")) return Double.parseDouble(text);
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            return text;
        }
    }

    /** A value as it is written in an expression. */
    public static String literal(Object value) {
        return value instanceof Boolean || value instanceof Number || value == null
                ? String.valueOf(value)
                : "'" + value.toString().replace("'", "''") + "'";
    }

    /** Assignment of a value to a qualified key. */
    public static String assignment(String key, Object value) {
        return "state." + key + " = " + literal(value);
    }

    /** Assignment that changes a qualified key only if it still has the expected value. */
    public static String assignment(String key, Object expected, Object value) {
        return "state.%s = (state.%s == %s ? %s : state.%s)"
                .formatted(key, key, literal(expected), literal(value), key);
    }

    /** @throws IllegalArgumentException if the expression can not be parsed */
    public static void requireValid(String expression) {
        try {
            new SpelExpressionParser().parseExpression(expression);
        } catch (ParseException e) {
            throw new IllegalArgumentException("Invalid expression " + expression + ": " + e.getSimpleMessage(), e);
        } catch (IllegalArgumentException | IllegalStateException e) {
            // Thrown by the parser too, e.g. for a missing operand
            throw new IllegalArgumentException("Invalid expression " + expression + ": " + e.getMessage(), e);
        }
    }
}
