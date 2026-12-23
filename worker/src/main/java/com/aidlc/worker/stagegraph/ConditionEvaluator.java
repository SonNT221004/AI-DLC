package com.aidlc.worker.stagegraph;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Đánh giá điều kiện bước trong stage graph, cú pháp con của JSON-logic. Hàm thuần, tất định:
 * gọi được trong code workflow.
 *
 * <p>Phép toán: {@code var} (tên biến phẳng, ví dụ {@code project.hasUi}, {@code flags.2.2};
 * dạng {@code ["tên", mặc định]} có giá trị mặc định), {@code ==}, {@code !=}, {@code !}, {@code !!},
 * {@code and}, {@code or}, {@code <}, {@code <=}, {@code >}, {@code >=}. Literal: boolean, số, chuỗi, null.
 *
 * <p>Biến không có trong bảng và không có mặc định → {@link UnknownVariableException}, để lỗi gõ sai tên
 * biến không âm thầm thành "false".
 */
public final class ConditionEvaluator {

    private static final Set<String> OPS = Set.of("var", "==", "!=", "!", "!!", "and", "or", "<", "<=", ">", ">=");

    private ConditionEvaluator() {
    }

    public static final class UnknownVariableException extends IllegalArgumentException {
        private final String variable;

        UnknownVariableException(String variable) {
            super("unknown variable: " + variable);
            this.variable = variable;
        }

        public String variable() {
            return variable;
        }
    }

    /** null = luôn chạy. */
    public static boolean test(JsonNode condition, Map<String, ?> vars) {
        return condition == null || truthy(eval(condition, vars));
    }

    /** Tên biến được tham chiếu; đồng thời kiểm tra cú pháp. */
    public static Set<String> variables(JsonNode condition) {
        Set<String> names = new LinkedHashSet<>();
        collect(condition, names);
        return names;
    }

    private static void collect(JsonNode node, Set<String> names) {
        if (node == null || node.isValueNode()) {
            return;
        }
        if (node.isArray()) {
            node.forEach(n -> collect(n, names));
            return;
        }
        String op = operator(node);
        JsonNode arg = node.get(op);
        if (op.equals("var")) {
            names.add(varName(arg));
            return;
        }
        collect(arg, names);
    }

    private static String operator(JsonNode node) {
        if (!node.isObject() || node.size() != 1) {
            throw new IllegalArgumentException("operation must be an object with one key: " + node);
        }
        Iterator<String> it = node.fieldNames();
        String op = it.next();
        if (!OPS.contains(op)) {
            throw new IllegalArgumentException("unsupported operator: " + op);
        }
        return op;
    }

    private static String varName(JsonNode arg) {
        JsonNode name = arg.isArray() ? arg.get(0) : arg;
        if (name == null || !name.isTextual() || name.asText().isBlank()) {
            throw new IllegalArgumentException("var needs a name: " + arg);
        }
        return name.asText();
    }

    private static Object eval(JsonNode node, Map<String, ?> vars) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isTextual()) {
            return node.textValue();
        }
        if (node.isArray()) {
            List<Object> values = new ArrayList<>();
            node.forEach(n -> values.add(eval(n, vars)));
            return values;
        }
        String op = operator(node);
        JsonNode arg = node.get(op);
        List<JsonNode> args = new ArrayList<>();
        if (arg.isArray() && !op.equals("var")) {
            arg.forEach(args::add);
        } else {
            args.add(arg);
        }
        return switch (op) {
            case "var" -> variable(arg, vars);
            case "!" -> !truthy(eval(args.get(0), vars));
            case "!!" -> truthy(eval(args.get(0), vars));
            case "and" -> {
                for (JsonNode a : args) {
                    if (!truthy(eval(a, vars))) {
                        yield false;
                    }
                }
                yield true;
            }
            case "or" -> {
                for (JsonNode a : args) {
                    if (truthy(eval(a, vars))) {
                        yield true;
                    }
                }
                yield false;
            }
            case "==" -> equal(eval(two(op, args, 0), vars), eval(two(op, args, 1), vars));
            case "!=" -> !equal(eval(two(op, args, 0), vars), eval(two(op, args, 1), vars));
            case "<", "<=", ">", ">=" -> {
                BigDecimal a = number(eval(two(op, args, 0), vars), op);
                BigDecimal b = number(eval(two(op, args, 1), vars), op);
                int c = a.compareTo(b);
                yield switch (op) {
                    case "<" -> c < 0;
                    case "<=" -> c <= 0;
                    case ">" -> c > 0;
                    default -> c >= 0;
                };
            }
            default -> throw new IllegalArgumentException("unsupported operator: " + op);
        };
    }

    private static JsonNode two(String op, List<JsonNode> args, int i) {
        if (args.size() != 2) {
            throw new IllegalArgumentException(op + " needs 2 arguments");
        }
        return args.get(i);
    }

    private static Object variable(JsonNode arg, Map<String, ?> vars) {
        String name = varName(arg);
        if (vars.containsKey(name)) {
            return normalize(vars.get(name));
        }
        if (arg.isArray() && arg.size() > 1) {
            return eval(arg.get(1), vars);
        }
        throw new UnknownVariableException(name);
    }

    private static Object normalize(Object v) {
        if (v instanceof Number n && !(v instanceof BigDecimal)) {
            return new BigDecimal(n.toString());
        }
        return v;
    }

    private static boolean equal(Object a, Object b) {
        if (a instanceof BigDecimal x && b instanceof BigDecimal y) {
            return x.compareTo(y) == 0;
        }
        return Objects.equals(a, b);
    }

    private static BigDecimal number(Object v, String op) {
        if (v instanceof BigDecimal d) {
            return d;
        }
        throw new IllegalArgumentException(op + " needs numbers, got " + v);
    }

    static boolean truthy(Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof BigDecimal d) {
            return d.signum() != 0;
        }
        if (v instanceof String s) {
            return !s.isEmpty();
        }
        if (v instanceof List<?> l) {
            return !l.isEmpty();
        }
        return true;
    }
}
