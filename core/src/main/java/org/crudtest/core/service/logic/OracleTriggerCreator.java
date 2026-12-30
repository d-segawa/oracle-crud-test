package org.crudtest.core.service.logic;

import java.sql.Types;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.crudtest.core.properties.ApplicationProperties;
import org.crudtest.core.service.bean.MetaTableInfo;
import org.crudtest.core.service.bean.MetaTableInfo.ColumnInfo;

public class OracleTriggerCreator {

    private static final String LS = System.lineSeparator();

    private static final String HEADER = String.join(LS,
            "CREATE OR REPLACE TRIGGER %1$s",
            "AFTER INSERT OR UPDATE OR DELETE ON %2$s",
            "FOR EACH ROW",
            "DECLARE",
            "  ref_id CHAR(17);",
            "  v_data CLOB;",
            "",
            "  -- 値を Base64 化して v_data に「項目名:値」を追記する",
            "  -- PL/SQL 内で評価するため RAW/VARCHAR2 は 32767 バイトまで扱える",
            "  -- （SQL 文中で評価すると RAW 2000 バイト上限で 4000 バイト項目がエラーになる）",
            "  PROCEDURE add_item(p_name IN VARCHAR2, p_value IN VARCHAR2) IS",
            "    v_enc VARCHAR2(32767);",
            "  BEGIN",
            "    v_enc := UTL_RAW.CAST_TO_VARCHAR2(",
            "               UTL_ENCODE.BASE64_ENCODE(",
            "                 UTL_I18N.STRING_TO_RAW(NVL(p_value, '<NULL>'))));",
            "    IF v_data IS NULL THEN",
            "      v_data := TO_CLOB(p_name || ':') || v_enc;",
            "    ELSE",
            "      v_data := v_data || TO_CLOB(',' || p_name || ':') || v_enc;",
            "    END IF;",
            "  END add_item;",
            "");

    private static final String NEW_ID = "TO_CHAR(SYSDATE, 'YYYYMMDDHH24MISS') || TO_CHAR(%1$s.NEXTVAL, 'FM000')";

    private static final String SET_REF_ID = "    ref_id := %1$s;";

    private static final String INSERT_SQL = String.join(LS,
            "    v_data := NULL;",
            "%6$s",
            "",
            "    INSERT INTO %1$s",
            "      (ID, TABLE_NAME, CRUD_TYPE, HISTORY_TYPE, DATA, INSERT_DATE, RECODE_TYPE, REFELENCE_ID)",
            "    VALUES",
            "      (%2$s, '%3$s', '%4$s', '%5$s', v_data, SYSDATE, '0', ref_id);");

    private static final String INSERT_ERROR_SQL = String.join(LS,
            "    INSERT INTO %1$s",
            "      (ID, TABLE_NAME, CRUD_TYPE, HISTORY_TYPE, DATA, INSERT_DATE, RECODE_TYPE, ERROR_INFO, REFELENCE_ID)",
            "    VALUES",
            "      (ref_id, '%2$s', '******', '***', '******', SYSDATE, '1', DBMS_UTILITY.FORMAT_ERROR_STACK, ref_id);");

    private static final String EXCEPTION = String.join(LS,
            "EXCEPTION",
            "  WHEN OTHERS THEN",
            "%1$s",
            "%2$s");

    private static final String ADD_ITEM = "    add_item('%1$s', %2$s);";

    private static final String INSERTING = String.join(LS,
            "  IF INSERTING THEN",
            "%1$s",
            "",
            "%2$s",
            "  END IF;",
            "");

    private static final String UPDATING = String.join(LS,
            "  IF UPDATING THEN",
            "%1$s",
            "",
            "    -- 更新前（OLD）",
            "%2$s",
            "",
            "    -- 更新後（NEW）",
            "%3$s",
            "  END IF;",
            "");

    private static final String DELETING = String.join(LS,
            "  IF DELETING THEN",
            "%1$s",
            "",
            "%2$s",
            "  END IF;",
            "");

    final String triggerName;

    final String logTableName;

    public OracleTriggerCreator(String triggerName, String logTableName) {
        this.triggerName = triggerName;
        this.logTableName = logTableName;
    }

    public String create(MetaTableInfo tableInfo) {
        validate(tableInfo);
        return String.join(LS,
                createHeader(tableInfo.getTableName(), triggerName),
                "BEGIN",
                createInserting(tableInfo),
                createUpdating(tableInfo),
                createDeleting(tableInfo),
                createException(tableInfo),
                "END;");
    }

    void validate(MetaTableInfo tableInfo) {
        if (tableInfo == null || tableInfo.getColumnList().isEmpty()) {
            throw new IllegalArgumentException("DBMetaData is empty");
        }
    }

    String createHeader(String tableName, String triggerName) {
        return String.format(HEADER, triggerName, tableName);
    }

    String createInserting(MetaTableInfo tableInfo) {
        return String.format(INSERTING, createSetRefId(),
                createInsertSql(tableInfo, "ref_id", "INSERT", "NEW", createNewInsertValues(tableInfo)));
    }

    String createUpdating(MetaTableInfo tableInfo) {
        return String.format(UPDATING, createSetRefId(),
                createInsertSql(tableInfo, "ref_id", "UPDATE", "OLD", createOldInsertValues(tableInfo)),
                createInsertSql(tableInfo, createNewId(), "UPDATE", "NEW", createNewInsertValues(tableInfo)));
    }

    String createDeleting(MetaTableInfo tableInfo) {
        return String.format(DELETING, createSetRefId(),
                createInsertSql(tableInfo, "ref_id", "DELETE", "OLD", createOldInsertValues(tableInfo)));
    }

    String createException(MetaTableInfo tableInfo) {
        return String.format(EXCEPTION, createSetRefId(),
                String.format(INSERT_ERROR_SQL, logTableName, tableInfo.getTableName()));
    }

    private String createInsertSql(MetaTableInfo tableInfo, String id, String crudType, String historyType,
            String addItems) {
        return String.format(INSERT_SQL, logTableName, id, tableInfo.getTableName(), crudType, historyType, addItems);
    }

    private String createNewId() {
        return String.format(NEW_ID, ApplicationProperties.LOG_SEQ_NAME.getValue());
    }

    private String createSetRefId() {
        return String.format(SET_REF_ID, createNewId());
    }

    String createNewInsertValues(MetaTableInfo ti) {
        return createAddItems(ti, this::createNewValue);
    }

    String createOldInsertValues(MetaTableInfo ti) {
        return createAddItems(ti, this::createOldValue);
    }

    private String createAddItems(MetaTableInfo ti, Function<ColumnInfo, String> toValue) {
        return ti.getColumnList().stream()
                .map(column -> String.format(ADD_ITEM, column.getColumnName(), toValue.apply(column)))
                .collect(Collectors.joining(LS));
    }

    String createNewValue(ColumnInfo column) {
        StringBuilder sb = new StringBuilder();
        switch (column.getDataType()) {

        case Types.NUMERIC:
        case Types.DECIMAL:
            sb.append("TO_CHAR(:NEW.").append(column.getColumnName()).append(")");
            break;

        case Types.TIMESTAMP:
            sb.append("TO_CHAR(:NEW.").append(column.getColumnName()).append(", 'YYYY/MM/DD HH24:MI:SS')");
            break;

        default:
            sb.append(":NEW.").append(column.getColumnName());
            break;
        }
        return sb.toString();
    }

    String createOldValue(ColumnInfo column) {
        StringBuilder sb = new StringBuilder();
        switch (column.getDataType()) {

        case Types.NUMERIC:
        case Types.DECIMAL:
            sb.append("TO_CHAR(:OLD.").append(column.getColumnName()).append(")");
            break;

        case Types.TIMESTAMP:
            sb.append("TO_CHAR(:OLD.").append(column.getColumnName()).append(", 'YYYY/MM/DD HH24:MI:SS')");
            break;

        default:
            sb.append(":OLD.").append(column.getColumnName());
            break;
        }
        return sb.toString();
    }

}
