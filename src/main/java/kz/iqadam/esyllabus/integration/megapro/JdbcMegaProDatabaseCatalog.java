package kz.iqadam.esyllabus.integration.megapro;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import javax.sql.DataSource;

final class JdbcMegaProDatabaseCatalog implements MegaProDatabaseCatalog {

    private static final Pattern FORBIDDEN_SQL = Pattern.compile(
            "\\b(insert|update|delete|merge|drop|alter|truncate|into|exec|execute|grant|revoke|backup|restore|dbcc)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern READ_ONLY_SQL = Pattern.compile("^(select|with)\\b", Pattern.CASE_INSENSITIVE);

    private final DataSource dataSource;
    private final String query;
    private final int queryTimeoutSeconds;
    private final int fetchSize;
    private final int maxRows;

    JdbcMegaProDatabaseCatalog(DataSource dataSource, MegaProDatabaseProperties properties) {
        this.dataSource = dataSource;
        this.query = validateReadOnlyQuery(properties.query());
        this.queryTimeoutSeconds = durationSeconds(properties.queryTimeout(), Duration.ofSeconds(30));
        this.fetchSize = positiveOrDefault(properties.fetchSize(), 500);
        this.maxRows = Math.min(positiveOrDefault(properties.maxRows(), 250_000), Integer.MAX_VALUE - 1);
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public List<MegaProCatalogRecord> loadCatalog() {
        try (var connection = dataSource.getConnection()) {
            connection.setReadOnly(true);
            try (var statement = connection.prepareStatement(query)) {
                statement.setQueryTimeout(queryTimeoutSeconds);
                statement.setFetchSize(fetchSize);
                statement.setMaxRows(maxRows + 1);
                try (var resultSet = statement.executeQuery()) {
                    return readRecords(resultSet);
                }
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(
                    "MegaPro database query failed (SQLState=%s, errorCode=%d): %s".formatted(
                            exception.getSQLState(),
                            exception.getErrorCode(),
                            exception.getMessage()
                    ),
                    exception
            );
        }
    }

    private List<MegaProCatalogRecord> readRecords(ResultSet resultSet) throws SQLException {
        var columns = columns(resultSet.getMetaData());
        var nativeMarc = columns.containsKey("marc_record");
        if (!nativeMarc) requireColumn(columns, "title");
        if (nativeMarc) requireColumn(columns, "external_id");
        var records = new ArrayList<MegaProCatalogRecord>();
        while (resultSet.next()) {
            if (records.size() >= maxRows) {
                throw new IllegalStateException("MegaPro database result exceeds maxRows=" + maxRows);
            }
            var marc = nativeMarc ? MegaProMarcRecordParser.parse(value(resultSet, columns, "marc_record")) : null;
            if (nativeMarc && preferred(value(resultSet, columns, "external_id")) == null) {
                throw new IllegalStateException("MegaPro MARC record has no stable external_id");
            }
            var title = preferred(value(resultSet, columns, "title"),
                    marc == null ? null : marc.title(), value(resultSet, columns, "fallback_title"));
            if (nativeMarc && title == null) {
                throw new IllegalStateException("MegaPro MARC record has no title; previous catalog must be retained");
            }
            records.add(new MegaProCatalogRecord(
                    value(resultSet, columns, "external_id"),
                    title,
                    preferred(value(resultSet, columns, "author"), marc == null ? null : marc.author()),
                    preferred(value(resultSet, columns, "isbn"), marc == null ? null : marc.isbn()),
                    preferred(value(resultSet, columns, "publication_year"), marc == null ? null : marc.publicationYear()),
                    preferred(value(resultSet, columns, "language"), marc == null ? null : marc.language()),
                    preferred(value(resultSet, columns, "resource_type"), marc == null ? null : marc.resourceType()),
                    preferred(value(resultSet, columns, "url"), marc == null ? null : marc.url()),
                    value(resultSet, columns, "discipline"),
                    preferred(value(resultSet, columns, "discipline_tags"), marc == null ? null : marc.disciplineTagsCsv())
            ));
        }
        return List.copyOf(records);
    }

    private Map<String, Integer> columns(ResultSetMetaData metadata) throws SQLException {
        var result = new HashMap<String, Integer>();
        for (var index = 1; index <= metadata.getColumnCount(); index++) {
            result.put(metadata.getColumnLabel(index).toLowerCase(Locale.ROOT), index);
        }
        return result;
    }

    private String preferred(String... values) {
        for (var value : values) {
            if (value != null && !value.isBlank()) return value.trim();
        }
        return null;
    }

    private void requireColumn(Map<String, Integer> columns, String column) {
        if (!columns.containsKey(column)) {
            throw new IllegalStateException("MegaPro database query must return the column alias '" + column + "'");
        }
    }

    private String value(ResultSet resultSet, Map<String, Integer> columns, String column) throws SQLException {
        var index = columns.get(column);
        return index == null ? null : resultSet.getString(index);
    }

    private String validateReadOnlyQuery(String value) {
        var normalized = value == null ? "" : value.strip();
        if (!READ_ONLY_SQL.matcher(normalized).find()) {
            throw new IllegalStateException("MEGAPRO_DB_QUERY must contain one SELECT statement");
        }
        if (normalized.contains(";")
                || normalized.contains("--")
                || normalized.contains("/*")
                || FORBIDDEN_SQL.matcher(normalized).find()) {
            throw new IllegalStateException("MEGAPRO_DB_QUERY must be a read-only SELECT without comments or extra statements");
        }
        return normalized;
    }

    private int durationSeconds(Duration value, Duration fallback) {
        var duration = value == null ? fallback : value;
        var seconds = Math.max(1, (duration.toMillis() + 999) / 1000);
        return (int) Math.min(Integer.MAX_VALUE, seconds);
    }

    private int positiveOrDefault(int value, int fallback) {
        return value > 0 ? value : fallback;
    }
}
