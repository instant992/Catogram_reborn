package org.telegram.ui.Components;

import java.math.*;
import java.util.*;
import java.util.regex.*;

final class CatMath {
    private static final MathContext MC = MathContext.DECIMAL64;
    private static final String SPACE = "[ \\u00a0\\u202f]";
    private static final String AMOUNT = "(?:\\d{1,3}(?:(?:" + SPACE + "|,)\\d{3}){1,3}|\\d{1,12})(?:[.,]\\d{1,2})?";
    private static final String UNIT = "(?:[$€£¥₸₴₺₾₹₽₩]|USD|EUR|GBP|CNY|KZT|UAH|TRY|GEL|INR|JPY|KRW|CHF|AED|BYN|AMD|UZS|AZN|KGS|CAD|AUD|HKD|THB|VND|RUB)";
    static final Pattern MONEY = Pattern.compile("(?<![\\p{L}\\d_])(?<!\\d[.,])(?:" + 
            "(" + UNIT + ")" + SPACE + "?(" + AMOUNT + ")|(" + AMOUNT + ")" + SPACE + "?(" + UNIT + "))" +
            "(?![\\p{L}\\d_]|[.,]\\d)",Pattern.CASE_INSENSITIVE);
    static String currency(Matcher m) {
        String unit = (m.group(1) == null ? m.group(4) : m.group(1)).toUpperCase(Locale.ROOT);
        return switch (unit) {
            case "$" -> "USD"; case "€" -> "EUR"; case "£" -> "GBP";
            case "¥" -> "CNY"; case "₸" -> "KZT"; case "₴" -> "UAH";
            case "₺" -> "TRY"; case "₾" -> "GEL"; case "₹" -> "INR";
            case "₩" -> "KRW"; case "₽" -> "RUB"; default -> unit;
        };
    }
    static BigDecimal amount(Matcher m) {
        String number = m.group(2) == null ? m.group(3) : m.group(2);
        return new BigDecimal(number.replaceAll(SPACE, "").replaceAll(",(?=\\d{3}(?:[,.]|$))", "").replace(',','.'));
    }
    static String inRubles(BigDecimal amount, BigDecimal rate) {
        java.text.DecimalFormatSymbols symbols = new java.text.DecimalFormatSymbols(Locale.ROOT);
        symbols.setGroupingSeparator('\u00a0');
        symbols.setDecimalSeparator(',');
        java.text.DecimalFormat format = new java.text.DecimalFormat("#,##0.##", symbols);
        BigDecimal value = amount.multiply(rate);
        if (value.signum()>0 && value.compareTo(new BigDecimal("0.01"))<0) return "< 0,01 ₽";
        return "≈ " + format.format(value) + " ₽";
    }
    static final Pattern CURRENCY = Pattern.compile("([+-]?\\d{1,12}(?:[.,]\\d{1,6})?)\\s*([a-zA-Z]{3})\\s+(?:(?:to|в)\\s+)?([a-zA-Z]{3})", Pattern.CASE_INSENSITIVE);
    private final String s;
    private int pos;
    private CatMath(String s) { this.s=s; }
    private boolean eat(char ch) {
        if (pos >= s.length() || s.charAt(pos)!=ch) return false;
        pos++;
        return true;
    }
    private BigDecimal number() {
        boolean negative = eat('-');
        BigDecimal v;
        if (eat('(')) {
            v = sum();
            if (!eat(')')) throw new IllegalArgumentException();
        } else {
            int start = pos;
            while (pos<s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos)=='.')) pos++;
            v = new BigDecimal(s.substring(start,pos),MC);
        }
        if (eat('%')) v=v.movePointLeft(2);
        return negative ? v.negate() : v;
    }
    private BigDecimal product() {
        BigDecimal n=number();
        while (true) {
            if (eat('*')) n=n.multiply(number(),MC);
            else if (eat('/')) n=n.divide(number(),MC);
            else return n;
        }
    }
    private BigDecimal sum() {
        BigDecimal n=product();
        while (true) {
            if (eat('+')) n=n.add(product(),MC);
            else if (eat('-')) n=n.subtract(product(),MC);
            else return n;
        }
    }
    static String calculate(String text) {
        if (text.isEmpty() || text.length()>96) return null;
        CatMath parser=new CatMath(text.replace(" ","").replace(',','.').replace('×','*').replace('÷','/').replace('−','-'));
        try {
            BigDecimal v=parser.sum().stripTrailingZeros();
            String result=v.toPlainString();
            return parser.pos==parser.s.length() && result.length()<=36 ? result : null;
        } catch (IllegalArgumentException | ArithmeticException e) { return null; }
    }
    static final class Rates {
        final Map<String,BigDecimal> rub=new HashMap<>();
        final String date;
        Rates(String xml) {
            Matcher d=Pattern.compile("Date=\"([0-9.]{10})\"").matcher(xml);
            if (!d.find()) throw new IllegalArgumentException();
            date=d.group(1);
            rub.put("RUB",BigDecimal.ONE);
            Matcher m=Pattern.compile("<CharCode>([A-Z]{3})</CharCode>\\s*<Nominal>(\\d+)</Nominal>[^<]*<Name>[^<]*</Name>\\s*<Value>([0-9.,]+)</Value>").matcher(xml);
            while(m.find()) rub.put(m.group(1), new BigDecimal(m.group(3).replace(',','.')).divide(new BigDecimal(m.group(2)),MC));
            if(!rub.containsKey("USD")) throw new IllegalArgumentException();
        }
        String convert(Matcher m) {
            BigDecimal from=rub.get(m.group(2).toUpperCase(Locale.ROOT));
            String code=m.group(3).toUpperCase(Locale.ROOT);
            BigDecimal to=rub.get(code);
            if(from==null || to==null) return null;
            return new BigDecimal(m.group(1).replace(',','.')).multiply(from).divide(to,2,RoundingMode.HALF_UP).toPlainString()+" "+code;
        }
    }
}
