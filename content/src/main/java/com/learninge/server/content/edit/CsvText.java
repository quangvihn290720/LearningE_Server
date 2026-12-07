package com.learninge.server.content.edit;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Đọc/ghi CSV (RFC 4180) như Excel và Google Sheets: bỏ BOM, nhận dấu phẩy, chấm phẩy (Excel máy Việt) hoặc tab,
 * nhớ số dòng của mỗi bản ghi để báo lỗi đúng dòng.
 */
public final class CsvText {
    static final String BOM = "﻿";

    private CsvText() {
    }

    /**
     * Một bản ghi và số dòng bắt đầu của nó trong tệp (dòng đầu là 1).
     */
    public record Row(int line, List<String> cells) {
        public boolean isBlank() {
            return cells.stream().allMatch(String::isBlank);
        }

        public String cell(int index) {
            return index >= 0 && index < cells.size() ? cells.get(index).strip() : "";
        }
    }

    /**
     * Mọi bản ghi không trống. Dấu ngăn cách đoán từ dòng đầu: có tab thì là tab, không thì dấu xuất hiện nhiều hơn
     * giữa phẩy và chấm phẩy (như app).
     */
    public static List<Row> read(String text) {
        String content = text.startsWith(BOM) ? text.substring(1) : text;
        List<Row> rows = split(content, delimiter(content));
        rows.removeIf(Row::isBlank);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Tệp CSV không có dòng nào");
        }
        return rows;
    }

    static char delimiter(String content) {
        String first = content.lines().filter(l -> !l.isBlank()).findFirst().orElse("");
        if (first.indexOf('\t') >= 0) {
            return '\t';
        }
        long commas = first.chars().filter(c -> c == ',').count();
        long semicolons = first.chars().filter(c -> c == ';').count();
        return semicolons > commas ? ';' : ',';
    }

    /**
     * Tách bản ghi theo {@code delimiter}; giữ cả bản ghi trống.
     */
    public static List<Row> split(String content, char delimiter) {
        List<Row> rows = new ArrayList<>();
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        int line = 1;
        int rowLine = 1;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '\n') {
                line++;
            }
            if (quoted) {
                if (c != '"') {
                    cell.append(c);
                } else if (i + 1 < content.length() && content.charAt(i + 1) == '"') {
                    cell.append(c);
                    i++;
                } else {
                    quoted = false;
                }
            } else if (c == '"' && cell.isEmpty()) {
                quoted = true;
            } else if (c == delimiter) {
                cells.add(take(cell));
            } else if (c == '\n') {
                cells.add(take(cell));
                rows.add(new Row(rowLine, cells));
                cells = new ArrayList<>();
                rowLine = line;
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("Dòng " + rowLine + " thiếu dấu nháy đóng \"");
        }
        if (!cell.isEmpty() || !cells.isEmpty()) {
            cells.add(take(cell));
            rows.add(new Row(rowLine, cells));
        }
        return rows;
    }

    /**
     * Tên cột đã chuẩn hóa: chữ thường, khoảng trắng và gạch ngang thành gạch dưới.
     */
    static String columnName(String header) {
        return header.strip().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }

    /**
     * Một dòng CSV ngăn bằng dấu phẩy, kết thúc bằng CRLF như Excel.
     */
    static String line(List<String> cells) {
        return String.join(",", cells.stream().map(CsvText::quote).toList()) + "\r\n";
    }

    private static String quote(String value) {
        if (value == null) {
            return "";
        }
        boolean plain = value.chars().noneMatch(c -> c == ',' || c == ';' || c == '\t' || c == '"' || c == '\n'
                || c == '\r') && value.equals(value.strip());
        return plain ? value : '"' + value.replace("\"", "\"\"") + '"';
    }

    private static String take(StringBuilder cell) {
        String value = cell.toString();
        cell.setLength(0);
        return value;
    }
}
