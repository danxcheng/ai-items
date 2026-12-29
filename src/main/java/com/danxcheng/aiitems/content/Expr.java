package com.danxcheng.aiitems.content;

import java.util.Map;

/** 受限数学表达式：数字、变量、+ - * / %、括号、sin/cos/clamp/lerp/ease/min/max/abs/floor、随机种子。 */
public final class Expr {
    private final String s;
    private final Map<String, Double> vars;
    private final long seed;
    private int pos;

    private Expr(String s, Map<String, Double> vars, long seed) {
        this.s = s;
        this.vars = vars;
        this.seed = seed;
    }

    public static double eval(String expr, Map<String, Double> vars, long seed) {
        if (expr == null) throw new IllegalArgumentException("null expr");
        Expr p = new Expr(expr.trim(), vars, seed);
        double v = p.parseExpr();
        p.ws();
        if (p.pos != p.s.length()) throw new IllegalArgumentException("trailing text at " + p.pos + ": " + expr);
        if (!Double.isFinite(v)) throw new IllegalArgumentException("non-finite result: " + expr);
        return v;
    }

    public static void check(String expr) {
        eval(expr, Map.of("t", 0.0, "time", 0.0, "seed", 0.0), 0L);
    }

    private void ws() {
        while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
    }

    private double parseExpr() {
        double v = parseTerm();
        while (true) {
            ws();
            if (pos >= s.length()) return v;
            char c = s.charAt(pos);
            if (c == '+') { pos++; v += parseTerm(); }
            else if (c == '-') { pos++; v -= parseTerm(); }
            else return v;
        }
    }

    private double parseTerm() {
        double v = parseUnary();
        while (true) {
            ws();
            if (pos >= s.length()) return v;
            char c = s.charAt(pos);
            if (c == '*') { pos++; v *= parseUnary(); }
            else if (c == '/') { pos++; double d = parseUnary(); v = d == 0 ? 0 : v / d; }
            else if (c == '%') { pos++; double d = parseUnary(); v = d == 0 ? 0 : v % d; }
            else return v;
        }
    }

    private double parseUnary() {
        ws();
        if (pos < s.length() && s.charAt(pos) == '-') { pos++; return -parseUnary(); }
        if (pos < s.length() && s.charAt(pos) == '+') { pos++; return parseUnary(); }
        return parsePrimary();
    }

    private double parsePrimary() {
        ws();
        if (pos >= s.length()) throw new IllegalArgumentException("unexpected end: " + s);
        char c = s.charAt(pos);
        if (c == '(') {
            pos++;
            double v = parseExpr();
            ws();
            if (pos >= s.length() || s.charAt(pos) != ')') throw new IllegalArgumentException("missing )");
            pos++;
            return v;
        }
        if (Character.isDigit(c) || c == '.') {
            int st = pos;
            pos++;
            while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) pos++;
            return Double.parseDouble(s.substring(st, pos));
        }
        if (Character.isLetter(c) || c == '_') {
            int st = pos;
            pos++;
            while (pos < s.length() && (Character.isLetterOrDigit(s.charAt(pos)) || s.charAt(pos) == '_')) pos++;
            String name = s.substring(st, pos);
            ws();
            if (pos < s.length() && s.charAt(pos) == '(') {
                pos++;
                java.util.List<Double> args = new java.util.ArrayList<>();
                ws();
                if (pos < s.length() && s.charAt(pos) != ')') {
                    args.add(parseExpr());
                    while (true) {
                        ws();
                        if (pos < s.length() && s.charAt(pos) == ',') { pos++; args.add(parseExpr()); }
                        else break;
                    }
                }
                ws();
                if (pos >= s.length() || s.charAt(pos) != ')') throw new IllegalArgumentException("missing ) for " + name);
                pos++;
                return call(name, args);
            }
            Double v = vars.get(name);
            if (v == null) throw new IllegalArgumentException("unknown variable: " + name);
            return v;
        }
        throw new IllegalArgumentException("bad char at " + pos + ": " + s);
    }

    private double call(String name, java.util.List<Double> a) {
        double x = a.isEmpty() ? 0 : a.get(0);
        return switch (name) {
            case "sin" -> Math.sin(x);
            case "cos" -> Math.cos(x);
            case "abs" -> Math.abs(x);
            case "floor" -> Math.floor(x);
            case "sqrt" -> Math.sqrt(Math.max(0, x));
            case "clamp" -> a.size() >= 3 ? Math.max(a.get(1), Math.min(a.get(2), x)) : x;
            case "lerp" -> a.size() >= 3 ? a.get(0) + (a.get(1) - a.get(0)) * a.get(2) : x;
            case "min" -> a.size() >= 2 ? Math.min(a.get(0), a.get(1)) : x;
            case "max" -> a.size() >= 2 ? Math.max(a.get(0), a.get(1)) : x;
            case "ease" -> a.size() >= 2 ? ease(x, a.get(1)) : x;
            case "rand" -> rand(a.size() >= 1 ? a.get(0) : 0);
            default -> throw new IllegalArgumentException("unknown function: " + name);
        };
    }

    private double rand(double n) {
        long h = seed * 0x9E3779B97F4A7C15L ^ Double.doubleToLongBits(n) * 0xBF58476D1CE4E5B9L;
        h ^= (h >>> 30); h *= 0xBF58476D1CE4E5B9L; h ^= (h >>> 27); h *= 0x94D049BB133111EBL; h ^= (h >>> 31);
        return (h >>> 11) / (double) (1L << 53);
    }

    public static double ease(double t, double kind) {
        int k = (int) kind;
        t = Math.max(0, Math.min(1, t));
        return switch (k) {
            case 1 -> t * t; // in quad
            case 2 -> 1 - (1 - t) * (1 - t); // out quad
            case 3 -> t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2; // in-out quad
            default -> t;
        };
    }
}
