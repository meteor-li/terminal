package com.terminal.service;

import com.terminal.dto.ExportRequest;
import com.terminal.dto.SQLRequest;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.util.*;
import java.util.Date;
import java.util.stream.Collectors;

@Service
public class SQLExecutorService {

    public Map<String, Object> executeSQL(SQLRequest request) {
        Map<String, Object> result = new HashMap<>();
        Connection conn = null;
        Statement stmt = null;

        try {
            conn = getConnection(request);
            stmt = conn.createStatement();

            String sql = request.getSql().trim();
            String sqlUpper = sql.toUpperCase();
            boolean isQuery = sqlUpper.startsWith("SELECT") || sqlUpper.startsWith("SHOW")
                    || sqlUpper.startsWith("DESC") || sqlUpper.startsWith("EXPLAIN");

            if (isQuery) {
                ResultSet rs = stmt.executeQuery(sql);
                ResultSetMetaData metaData = rs.getMetaData();
                int columnCount = metaData.getColumnCount();

                List<String> columns = new ArrayList<>();
                for (int i = 1; i <= columnCount; i++) {
                    columns.add(metaData.getColumnName(i));
                }

                List<Map<String, Object>> rows = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (String col : columns) {
                        row.put(col, rs.getObject(col));
                    }
                    rows.add(row);
                }
                rs.close();

                result.put("success", true);
                Map<String, Object> data = new HashMap<>();
                data.put("columns", columns);
                data.put("rows", rows);
                result.put("data", data);
            } else {
                int affectedRows = stmt.executeUpdate(sql);
                result.put("success", true);
                Map<String, Object> data = new HashMap<>();
                data.put("affectedRows", affectedRows);
                result.put("data", data);
            }
        } catch (SQLException e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        } finally {
            try { if (stmt != null) stmt.close(); } catch (SQLException e) {}
            try { if (conn != null) conn.close(); } catch (SQLException e) {}
        }
        return result;
    }

    public boolean testConnection(SQLRequest request) {
        try (Connection conn = getConnection(request)) {
            return conn != null && !conn.isClosed();
        } catch (Exception e) {
            return false;
        }
    }

    private Connection getConnection(SQLRequest request) throws SQLException {
        String url;
        String driver;

        switch (request.getDbType().toLowerCase()) {
            case "mysql":
                driver = "com.mysql.cj.jdbc.Driver";
                url = "jdbc:mysql://" + request.getHost() + ":" + request.getPort() + "/" + request.getDatabase()
                        + "?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true";
                break;
            case "goldendb":
                driver = "com.goldendb.jdbc.Driver";
                url = "jdbc:goldendb://" + request.getHost() + ":" + request.getPort() + "/" + request.getDatabase()
                        + "?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true";
                break;
            case "postgresql":
                driver = "org.postgresql.Driver";
                url = "jdbc:postgresql://" + request.getHost() + ":" + request.getPort() + "/" + request.getDatabase();
                break;
            case "sqlserver":
                driver = "com.microsoft.sqlserver.jdbc.SQLServerDriver";
                url = "jdbc:sqlserver://" + request.getHost() + ":" + request.getPort() + ";databaseName=" + request.getDatabase();
                break;
            case "h2":
                driver = "org.h2.Driver";
                url = "jdbc:h2:mem:" + request.getDatabase() + ";DB_CLOSE_DELAY=-1";
                break;
            default:
                driver = "com.mysql.cj.jdbc.Driver";
                url = "jdbc:mysql://" + request.getHost() + ":" + request.getPort() + "/" + request.getDatabase()
                        + "?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true";
        }

        try {
            Class.forName(driver);
        } catch (ClassNotFoundException e) {
            throw new SQLException("驱动未找到: " + driver);
        }

        return DriverManager.getConnection(url, request.getUsername(), request.getPassword());
    }

    // 在 SQLExecutorService 类中添加
    public String exportTableToSQL(ExportRequest request) throws SQLException {
        StringBuilder sql = new StringBuilder();

        sql.append("-- ===========================================\n");
        sql.append("-- 表名: ").append(request.getTableName()).append("\n");
        sql.append("-- 导出时间: ").append(new Date()).append("\n");
        sql.append("-- 数据库类型: ").append(request.getDbType()).append("\n");
        sql.append("-- ===========================================\n\n");

        Connection conn = null;
        try {
            conn = getConnectionFromRequest(request);

            // 1. 导出表结构
            if (request.isIncludeCreateTable()) {
                String createTableSQL = getCreateTableSQL(conn, request.getTableName(), request.getDbType());
                if (createTableSQL != null && !createTableSQL.isEmpty()) {
                    if (request.isIncludeDropTable()) {
                        sql.append("DROP TABLE IF EXISTS `").append(request.getTableName()).append("`;\n\n");
                    }
                    sql.append(createTableSQL).append(";\n\n");
                }
            }

            // 2. 导出数据
            sql.append("-- 数据插入\n");
            Statement stmt = conn.createStatement();
            ResultSet rs = stmt.executeQuery("SELECT * FROM " + request.getTableName());
            ResultSetMetaData metaData = rs.getMetaData();
            int columnCount = metaData.getColumnCount();

            List<String> columnNames = new ArrayList<>();
            List<String> columnTypes = new ArrayList<>();
            for (int i = 1; i <= columnCount; i++) {
                columnNames.add(metaData.getColumnName(i));
                columnTypes.add(metaData.getColumnTypeName(i));
            }

            int rowCount = 0;
            while (rs.next()) {
                sql.append("INSERT INTO `").append(request.getTableName()).append("` (");
                sql.append(columnNames.stream().map(c -> "`" + c + "`").collect(java.util.stream.Collectors.joining(", ")));
                sql.append(") VALUES (");

                for (int i = 1; i <= columnCount; i++) {
                    if (i > 1) sql.append(", ");
                    Object value = rs.getObject(i);
                    String columnType = columnTypes.get(i - 1);

                    if (value == null) {
                        sql.append("NULL");
                    } else if (value instanceof String) {
                        String str = (String) value;
                        str = str.replace("'", "\\'");
                        str = str.replace("\n", "\\n");
                        str = str.replace("\r", "\\r");
                        sql.append("'").append(str).append("'");
                    } else if (value instanceof Date || value instanceof Timestamp) {
                        sql.append("'").append(value.toString()).append("'");
                    } else if (value instanceof Time) {
                        sql.append("'").append(value.toString()).append("'");
                    } else if (value instanceof byte[]) {
                        sql.append("NULL"); // 跳过 BLOB 字段
                    } else {
                        sql.append(value.toString());
                    }
                }
                sql.append(");\n");
                rowCount++;

                // 每 1000 条添加一个换行，提高可读性
                if (rowCount % 1000 == 0) {
                    sql.append("\n");
                }
            }

            rs.close();
            stmt.close();

            sql.append("\n-- ===========================================\n");
            sql.append("-- 导出完成，共 ").append(rowCount).append(" 条记录\n");
            sql.append("-- ===========================================\n");

            return sql.toString();

        } finally {
            if (conn != null) conn.close();
        }
    }

    private Connection getConnectionFromRequest(ExportRequest request) throws SQLException {
        String url;
        String driver;

        switch (request.getDbType().toLowerCase()) {
            case "mysql":
                driver = "com.mysql.cj.jdbc.Driver";
                url = "jdbc:mysql://" + request.getHost() + ":" + request.getPort() + "/" + request.getDatabase()
                        + "?useSSL=false&serverTimezone=UTC";
                break;
            case "goldendb":
                driver = "com.goldendb.jdbc.Driver";
                url = "jdbc:goldendb://" + request.getHost() + ":" + request.getPort() + "/" + request.getDatabase()
                        + "?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true";
                break;
            case "postgresql":
                driver = "org.postgresql.Driver";
                url = "jdbc:postgresql://" + request.getHost() + ":" + request.getPort() + "/" + request.getDatabase();
                break;
            case "sqlserver":
                driver = "com.microsoft.sqlserver.jdbc.SQLServerDriver";
                url = "jdbc:sqlserver://" + request.getHost() + ":" + request.getPort() + ";databaseName=" + request.getDatabase();
                break;
            case "h2":
                driver = "org.h2.Driver";
                url = "jdbc:h2:mem:" + request.getDatabase() + ";DB_CLOSE_DELAY=-1";
                break;
            default:
                driver = "com.mysql.cj.jdbc.Driver";
                url = "jdbc:mysql://" + request.getHost() + ":" + request.getPort() + "/" + request.getDatabase();
        }

        try {
            Class.forName(driver);
        } catch (ClassNotFoundException e) {
            throw new SQLException("驱动未找到: " + driver);
        }

        return DriverManager.getConnection(url, request.getUsername(), request.getPassword());
    }

    private String getCreateTableSQL(Connection conn, String tableName, String dbType) throws SQLException {
        if (dbType.equalsIgnoreCase("mysql") || dbType.equalsIgnoreCase("goldendb")) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery("SHOW CREATE TABLE " + tableName)) {
                if (rs.next()) {
                    return rs.getString(2);
                }
            }
        } else if (dbType.equalsIgnoreCase("postgresql")) {
            // PostgreSQL 获取建表语句
            StringBuilder sb = new StringBuilder();
            sb.append("CREATE TABLE ").append(tableName).append(" (\n");

            DatabaseMetaData metaData = conn.getMetaData();
            ResultSet columns = metaData.getColumns(null, null, tableName, null);

            List<String> columnDefs = new ArrayList<>();
            while (columns.next()) {
                String colName = columns.getString("COLUMN_NAME");
                String colType = columns.getString("TYPE_NAME");
                int colSize = columns.getInt("COLUMN_SIZE");
                String nullable = columns.getString("IS_NULLABLE");

                String colDef = "  `" + colName + "` " + colType;
                if (colSize > 0 && !colType.equals("text")) {
                    colDef += "(" + colSize + ")";
                }
                if ("NO".equals(nullable)) {
                    colDef += " NOT NULL";
                }
                columnDefs.add(colDef);
            }
            columns.close();

            sb.append(String.join(",\n", columnDefs));
            sb.append("\n)");
            return sb.toString();
        }
        return null;
    }
}
