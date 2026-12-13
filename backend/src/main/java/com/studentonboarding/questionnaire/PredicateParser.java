package com.studentonboarding.questionnaire;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Recursive-descent parser for the eligibility DSL:
 *   expr := and ( OR and )*
 *   and  := atom ( AND atom )*
 *   atom := '(' expr ')' | ID '=' VALUE | ID IN '(' VALUE ( ',' VALUE )* ')'
 * Keywords are case-insensitive. VALUE is a bare word ([A-Za-z0-9_-]) or a quoted string.
 */
public final class PredicateParser {

    public static class SyntaxException extends RuntimeException {
        public SyntaxException(String msg) { super(msg); }
    }

    private final List<String> tokens;
    private int pos;

    private PredicateParser(List<String> tokens) { this.tokens = tokens; }

    public static Predicate parse(String text) {
        if (text == null || text.isBlank()) return Predicate.ALWAYS;
        PredicateParser p = new PredicateParser(tokenize(text));
        Predicate result = p.expr();
        if (p.pos < p.tokens.size()) throw new SyntaxException("Unexpected '" + p.tokens.get(p.pos) + "'");
        return result;
    }

    private Predicate expr() {
        List<Predicate> parts = new ArrayList<>(List.of(and()));
        while (peekKeyword("OR")) { pos++; parts.add(and()); }
        return parts.size() == 1 ? parts.get(0) : new Predicate.Or(parts);
    }

    private Predicate and() {
        List<Predicate> parts = new ArrayList<>(List.of(atom()));
        while (peekKeyword("AND")) { pos++; parts.add(atom()); }
        return parts.size() == 1 ? parts.get(0) : new Predicate.And(parts);
    }

    private Predicate atom() {
        String t = next("a question id or '('");
        if (t.equals("(")) {
            Predicate inner = expr();
            expect(")");
            return inner;
        }
        if (!t.matches("[A-Za-z][A-Za-z0-9_]*") || isKeyword(t)) throw new SyntaxException("Expected a question id but found '" + t + "'");
        String op = next("'=' or IN");
        if (op.equals("=")) return new Predicate.Eq(t, value(next("a value")));
        if (op.equalsIgnoreCase("IN")) {
            expect("(");
            Set<String> values = new LinkedHashSet<>();
            values.add(value(next("a value")));
            while (peek(",")) { pos++; values.add(value(next("a value"))); }
            expect(")");
            return new Predicate.In(t, values);
        }
        throw new SyntaxException("Expected '=' or IN after " + t + " but found '" + op + "'");
    }

    private static String value(String t) {
        if (t.startsWith("\"") || t.startsWith("'")) return t.substring(1, t.length() - 1);
        if (t.equals("(") || t.equals(")") || t.equals(",") || t.equals("=") || isKeyword(t)) throw new SyntaxException("Expected a value but found '" + t + "'");
        return t;
    }

    private static boolean isKeyword(String t) {
        return t.equalsIgnoreCase("AND") || t.equalsIgnoreCase("OR") || t.equalsIgnoreCase("IN");
    }

    private boolean peekKeyword(String k) { return pos < tokens.size() && tokens.get(pos).equalsIgnoreCase(k); }
    private boolean peek(String s) { return pos < tokens.size() && tokens.get(pos).equals(s); }

    private String next(String expected) {
        if (pos >= tokens.size()) throw new SyntaxException("Unexpected end of rule; expected " + expected);
        return tokens.get(pos++);
    }

    private void expect(String s) {
        String t = next("'" + s + "'");
        if (!t.equals(s)) throw new SyntaxException("Expected '" + s + "' but found '" + t + "'");
    }

    private static List<String> tokenize(String s) {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) { i++; continue; }
            if ("()=,".indexOf(c) >= 0) { out.add(String.valueOf(c)); i++; continue; }
            if (c == '"' || c == '\'') {
                int end = s.indexOf(c, i + 1);
                if (end < 0) throw new SyntaxException("Unterminated quoted value");
                out.add(s.substring(i, end + 1));
                i = end + 1;
                continue;
            }
            int start = i;
            while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_' || s.charAt(i) == '-')) i++;
            if (start == i) throw new SyntaxException("Unexpected character '" + c + "'");
            out.add(s.substring(start, i));
        }
        return out;
    }
}
