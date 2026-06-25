package com.terminal.service;

import com.terminal.dto.ExportRequest;
import com.terminal.dto.SQLRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.Date;
import java.util.stream.Collectors;

@Slf4j
@Service
public class SQLExecutorPoolService {

    @Autowired
    private ConnectionPoolManager connectionPoolManager;

    @Autowired
    private SqlSafetyValidator sqlSafetyValidator;

    /**
     * 执行 SQL（使用连接池）
     */
    public Map<String, Object> executeSQL(SQLRequest request) {
        Map<String, Object> result = new HashMap<>();
        Connection conn = null;
        Statement stmt = null;
        ResultSet rs = null;

        try {
            String sql = sqlSafetyValidator.sanitizeExecutableSql(request.getSql());

            // 从连接池获取连接
            conn = connectionPoolManager.getConnection(
                    request.getDbType(), request.getHost(), request.getPort(),
                    request.getDatabase(), request.getUsername(), request.getPassword()
            );

            stmt = conn.createStatement();
            String sqlUpper = sql.toUpperCase();
            boolean isQuery = sqlUpper.startsWith("SELECT") || sqlUpper.startsWith("SHOW")
                    || sqlUpper.startsWith("DESC") || sqlUpper.startsWith("EXPLAIN");

            if (isQuery) {
                rs = stmt.executeQuery(sql);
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
                        Object value = rs.getObject(col);
                        // 处理特殊类型
                        if (value instanceof Clob) {
                            Clob clob = (Clob) value;
                            value = clob.getSubString(1, (int) clob.length());
                        } else if (value instanceof Blob) {
                            value = "[BLOB数据]";
                        }
                        row.put(col, value);
                    }
                    rows.add(row);
                }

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
        } catch (Exception e) {
            log.error("executeSQL e:{}",e);
            result.put("success", false);
            result.put("message", e.getMessage());
        } finally {
            // 只关闭 ResultSet 和 Statement，Connection 归还到连接池
            closeQuietly(rs);
            closeQuietly(stmt);
            closeQuietly(conn);  // 归还连接到连接池，不是真正关闭
        }
        return result;
    }

    /**
     * 测试连接（使用连接池）
     */
    public boolean testConnection(SQLRequest request) {
        Connection conn = null;
        try {
            conn = connectionPoolManager.getConnection(
                    request.getDbType(), request.getHost(), request.getPort(),
                    request.getDatabase(), request.getUsername(), request.getPassword()
            );
            return conn != null && !conn.isClosed() && conn.isValid(3);
        } catch (Exception e) {
            log.error("testConnection e:{}",e);
            return false;
        } finally {
            closeQuietly(conn);
        }
    }

    /**
     * 导出表数据（使用连接池）
     */
    public String exportTableToSQL(ExportRequest request) throws Exception {
        StringBuilder sql = new StringBuilder();
        Connection conn = null;
        Statement stmt = null;
        ResultSet rs = null;

        try {
            validateExportRequest(request);

            conn = connectionPoolManager.getConnection(
                    request.getDbType(), request.getHost(), request.getPort(),
                    request.getDatabase(), request.getUsername(), request.getPassword()
            );

            // 导出表结构
            if (request.isIncludeCreateTable()) {
                String createTableSQL = getCreateTableSQL(conn, request.getTableName(), request.getDbType());
                if (createTableSQL != null && !createTableSQL.isEmpty()) {
                    if (request.isIncludeDropTable()) {
                        sql.append("DROP TABLE IF EXISTS `").append(request.getTableName()).append("`;\n\n");
                    }
                    sql.append(createTableSQL).append(";\n\n");
                }
            }

            // 导出数据
            stmt = conn.createStatement();
            rs = stmt.executeQuery("SELECT * FROM " + request.getTableName());
            ResultSetMetaData metaData = rs.getMetaData();
            int columnCount = metaData.getColumnCount();

            List<String> columnNames = new ArrayList<>();
            for (int i = 1; i <= columnCount; i++) {
                columnNames.add(metaData.getColumnName(i));
            }

            int rowCount = 0;
            while (rs.next()) {
                sql.append("INSERT INTO `").append(request.getTableName()).append("` (");
                sql.append(columnNames.stream().map(c -> "`" + c + "`").collect(java.util.stream.Collectors.joining(", ")));
                sql.append(") VALUES (");

                for (int i = 1; i <= columnCount; i++) {
                    if (i > 1) sql.append(", ");
                    Object value = rs.getObject(i);

                    if (value == null) {
                        sql.append("NULL");
                    } else if (value instanceof String) {
                        String str = (String) value;
                        str = str.replace("'", "\\'");
                        sql.append("'").append(str).append("'");
                    } else if (value instanceof Date || value instanceof Timestamp) {
                        sql.append("'").append(value.toString()).append("'");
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

            sql.append("\n-- 导出完成，共 ").append(rowCount).append(" 条记录\n");
            return sql.toString();

        } finally {
            closeQuietly(rs);
            closeQuietly(stmt);
            closeQuietly(conn);
        }
    }

    /**
     * 流式导出大表（分批查询，避免 OOM）
     */
    public void exportLargeTableToStream(ExportRequest request, OutputStream outputStream) throws Exception {
        Connection conn = null;
        Statement stmt = null;
        ResultSet rs = null;

        try {
            validateExportRequest(request);

            conn = connectionPoolManager.getConnection(
                    request.getDbType(), request.getHost(), request.getPort(),
                    request.getDatabase(), request.getUsername(), request.getPassword()
            );

            // 写入文件头
            String header = String.format("-- ===========================================\n" +
                            "-- 表名: %s\n" +
                            "-- 导出时间: %s\n" +
                            "-- 导出条件: %s\n" +
                            "-- ===========================================\n\n",
                    request.getTableName(), new Date(),
                    request.getWhereCondition() != null ? request.getWhereCondition() : "全部数据");
            outputStream.write(header.getBytes(StandardCharsets.UTF_8));

            // 写入建表语句
            if (request.isIncludeCreateTable()) {
                String createTableSQL = getCreateTableSQL(conn, request.getTableName(), request.getDbType());
                if (createTableSQL != null) {
                    outputStream.write(createTableSQL.getBytes(StandardCharsets.UTF_8));
                    outputStream.write(";\n\n".getBytes(StandardCharsets.UTF_8));
                }
            }

            // 使用游标方式分批查询（MySQL需要设置）
            if (request.getDbType().equalsIgnoreCase("mysql") || request.getDbType().equalsIgnoreCase("goldendb")) {
                stmt = conn.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
                stmt.setFetchSize(Integer.MIN_VALUE); // MySQL 流式读取关键设置
            } else {
                stmt = conn.createStatement();
                stmt.setFetchSize(1000); // PostgreSQL/SQL Server 每次获取1000条
            }

            // 构建查询 SQL（支持 WHERE 条件）
            String querySQL = buildSelectSQL(request);
            rs = stmt.executeQuery(querySQL);

            ResultSetMetaData metaData = rs.getMetaData();
            int columnCount = metaData.getColumnCount();

            List<String> columnNames = new ArrayList<>();
            for (int i = 1; i <= columnCount; i++) {
                columnNames.add(metaData.getColumnName(i));
            }

            // 写入 INSERT 语句
            int batchSize = 0;
            long rowCount = 0;

            outputStream.write("-- 数据插入\n".getBytes(StandardCharsets.UTF_8));

            while (rs.next()) {
                StringBuilder insertSQL = new StringBuilder();
                insertSQL.append("INSERT INTO `").append(request.getTableName()).append("` (");
                insertSQL.append(columnNames.stream().map(c -> "`" + c + "`").collect(Collectors.joining(", ")));
                insertSQL.append(") VALUES (");

                for (int i = 1; i <= columnCount; i++) {
                    if (i > 1) insertSQL.append(", ");
                    Object value = rs.getObject(i);

                    if (value == null) {
                        insertSQL.append("NULL");
                    } else if (value instanceof String) {
                        String str = (String) value;
                        str = str.replace("'", "\\'");
                        str = str.replace("\n", "\\n");
                        str = str.replace("\r", "\\r");
                        insertSQL.append("'").append(str).append("'");
                    } else if (value instanceof Date || value instanceof Timestamp) {
                        insertSQL.append("'").append(value.toString()).append("'");
                    } else if (value instanceof byte[]) {
                        insertSQL.append("NULL"); // 跳过 BLOB
                    } else {
                        insertSQL.append(value.toString());
                    }
                }
                insertSQL.append(");\n");

                outputStream.write(insertSQL.toString().getBytes(StandardCharsets.UTF_8));
                rowCount++;

                // 每 1000 条刷新一次缓冲区
                if (++batchSize % 1000 == 0) {
                    outputStream.flush();
                    insertSQL.append("\n");
                }
            }

            outputStream.flush();

            // 写入完成信息
            String footer = String.format("\n-- ===========================================\n" +
                    "-- 导出完成，共 %d 条记录\n" +
                    "-- ===========================================\n", rowCount);
            outputStream.write(footer.getBytes(StandardCharsets.UTF_8));

        } finally {
            closeQuietly(rs);
            closeQuietly(stmt);
            closeQuietly(conn);
        }
    }

    /**
     * 构建查询 SQL（支持 WHERE 条件、分页）
     */
    private String buildSelectSQL(ExportRequest request) {
        StringBuilder sql = new StringBuilder("SELECT * FROM " + request.getTableName());

        // 添加 WHERE 条件
        if (request.getWhereCondition() != null && !request.getWhereCondition().trim().isEmpty()) {
            sql.append(" WHERE ").append(request.getWhereCondition());
        }

        // 添加排序
        if (request.getOrderBy() != null && !request.getOrderBy().trim().isEmpty()) {
            sql.append(" ORDER BY ").append(request.getOrderBy());
        }

        // 添加 LIMIT 限制（防止导出过多数据）
        if (request.getLimit() > 0) {
            sql.append(" LIMIT ").append(request.getLimit());
        }

        return sql.toString();
    }

    private void validateExportRequest(ExportRequest request) throws java.io.IOException {
        // 导出接口存在表名/条件拼接，先把高风险输入挡在 service 边界外。
        sqlSafetyValidator.validateTableName(request.getTableName());
        sqlSafetyValidator.validateWhereClause(request.getWhereCondition());
        sqlSafetyValidator.validateOrderBy(request.getOrderBy());
    }

    /**
     * 获取建表语句
     */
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

    /**
     * 静默关闭资源
     */
    private void closeQuietly(AutoCloseable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception e) {
                // 忽略关闭异常
                e.printStackTrace();
            }
        }
    }
}
