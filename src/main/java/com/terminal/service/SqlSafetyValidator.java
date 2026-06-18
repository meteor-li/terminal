package com.terminal.service;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 为表导出等高风险场景提供轻量输入校验，先收紧对象名和明显危险片段。
 */
@Component
public class SqlSafetyValidator {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_$.]+");
    private static final Pattern ORDER_BY = Pattern.compile("[A-Za-z0-9_$.\\s,`\"]+");

    public void validateTableName(String tableName) throws IOException {
        if (tableName == null || !IDENTIFIER.matcher(tableName).matches()) {
            throw new IOException("表名不合法");
        }
    }

    public void validateWhereClause(String whereCondition) throws IOException {
        if (whereCondition == null || whereCondition.trim().isEmpty()) {
            return;
        }
        String normalized = normalize(whereCondition);
        rejectDangerousFragments(normalized, "WHERE 条件");
    }

    public void validateOrderBy(String orderBy) throws IOException {
        if (orderBy == null || orderBy.trim().isEmpty()) {
            return;
        }
        if (!ORDER_BY.matcher(orderBy).matches()) {
            throw new IOException("排序字段不合法");
        }
        rejectDangerousFragments(normalize(orderBy), "排序字段");
    }

    public void validateExecutableSql(String sql) throws IOException {
        sanitizeExecutableSql(sql);
    }

    public String sanitizeExecutableSql(String sql) throws IOException {
        if (sql == null || sql.trim().isEmpty()) {
            throw new IOException("SQL 不能为空");
        }

        // SQL 控制台先仅做最轻量的规整，避免影响常见管理语句体验。
        String sanitized = stripTrailingSemicolons(sql.trim());
        if (sanitized.isEmpty()) {
            throw new IOException("SQL 不能为空");
        }
        return sanitized;
    }

    private void rejectDangerousFragments(String normalized, String label) throws IOException {
        if (normalized.contains("--") || normalized.contains("/*") || normalized.contains("*/")) {
            throw new IOException(label + "包含注释语法，已拒绝执行");
        }
        if (normalized.contains(" union ") || normalized.contains(" into outfile ") || normalized.contains(" load_file(")) {
            throw new IOException(label + "包含高风险片段，已拒绝执行");
        }
    }

    private String normalize(String value) {
        return " " + value.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ") + " ";
    }

    private String stripTrailingSemicolons(String sql) {
        String sanitized = sql;
        while (sanitized.endsWith(";")) {
            sanitized = sanitized.substring(0, sanitized.length() - 1).trim();
        }
        return sanitized;
    }
}
