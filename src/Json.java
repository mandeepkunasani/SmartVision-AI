import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tiny JSON helpers: build objects by hand, or turn SQL result sets straight into JSON. */
public final class Json {

    private Json() {}

    /** Ordered key/value builder: Json.obj().put("a", 1).put("b", "x").toString() */
    public static Obj obj() { return new Obj(); }

    public static final class Obj {
        private final Map<String, String> fields = new LinkedHashMap<>();

        public Obj put(String key, String value) { fields.put(key, HttpUtil.q(value)); return this; }
        public Obj put(String key, int value) { fields.put(key, String.valueOf(value)); return this; }
        public Obj put(String key, long value) { fields.put(key, String.valueOf(value)); return this; }
        public Obj put(String key, double value) { fields.put(key, String.valueOf(value)); return this; }
        public Obj put(String key, boolean value) { fields.put(key, String.valueOf(value)); return this; }
        public Obj put(String key, Integer value) { fields.put(key, value == null ? "null" : value.toString()); return this; }
        /** Insert already-encoded JSON (an array or object). */
        public Obj raw(String key, String json) { fields.put(key, json == null ? "null" : json); return this; }

        @Override public String toString() {
            StringBuilder b = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<String, String> e : fields.entrySet()) {
                if (!first) b.append(',');
                first = false;
                b.append(HttpUtil.q(e.getKey())).append(':').append(e.getValue());
            }
            return b.append('}').toString();
        }
    }

    public static String array(List<?> items) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) b.append(',');
            b.append(items.get(i));
        }
        return b.append(']').toString();
    }

    /** Every row of the result set as a JSON object, keyed by column label. */
    public static String rows(ResultSet rs) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        int n = md.getColumnCount();
        StringBuilder b = new StringBuilder("[");
        boolean first = true;
        while (rs.next()) {
            if (!first) b.append(',');
            first = false;
            b.append(row(rs, md, n));
        }
        return b.append(']').toString();
    }

    /** The current row as a JSON object, or "null" if there is no row. */
    public static String one(ResultSet rs) throws SQLException {
        if (!rs.next()) return "null";
        ResultSetMetaData md = rs.getMetaData();
        return row(rs, md, md.getColumnCount());
    }

    private static String row(ResultSet rs, ResultSetMetaData md, int n) throws SQLException {
        StringBuilder b = new StringBuilder("{");
        for (int i = 1; i <= n; i++) {
            if (i > 1) b.append(',');
            b.append(HttpUtil.q(md.getColumnLabel(i))).append(':');
            switch (md.getColumnType(i)) {
                case Types.INTEGER: case Types.BIGINT: case Types.SMALLINT: case Types.TINYINT:
                case Types.DECIMAL: case Types.NUMERIC: case Types.DOUBLE: case Types.FLOAT: case Types.REAL: {
                    String v = rs.getString(i);
                    b.append(v == null ? "null" : v);
                    break;
                }
                case Types.BIT: case Types.BOOLEAN: {
                    boolean v = rs.getBoolean(i);
                    b.append(rs.wasNull() ? "null" : String.valueOf(v));
                    break;
                }
                default:
                    b.append(HttpUtil.q(rs.getString(i)));
            }
        }
        return b.append('}').toString();
    }
}
