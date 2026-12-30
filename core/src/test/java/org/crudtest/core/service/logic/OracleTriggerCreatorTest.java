package org.crudtest.core.service.logic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Types;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.crudtest.core.service.bean.MetaTableInfo;
import org.crudtest.core.service.bean.MetaTableInfo.ColumnInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link OracleTriggerCreator} のテスト。DBには接続しない。
 */
class OracleTriggerCreatorTest {

    private static final String EXPECTED_SQL = "/after_XX_SAMPLEPAY_RES_T_trigger.sql";

    private final OracleTriggerCreator creator = new OracleTriggerCreator("XX_SAMPLEPAY_RES_T", "XXX_CRUD_LOG_T");

    @Test
    @DisplayName("SAMPLEPAY_RES_Tの列定義から、期待するトリガーのDDLを生成する")
    void createsExpectedTrigger() throws Exception {
        MetaTableInfo tableInfo = tableInfo(
                column("SPS_SAMPLEPAY_SEQ", Types.VARCHAR),
                column("MEMO_1", Types.VARCHAR),
                column("MEMO_2", Types.VARCHAR),
                column("MEMO_3", Types.VARCHAR),
                column("MEMO_4", Types.VARCHAR),
                // OracleのJDBCドライバは、DATE型の列をTypes.TIMESTAMPとして返す
                column("INSERT_DATE", Types.TIMESTAMP),
                column("UPDATE_DATE", Types.TIMESTAMP),
                column("VERSION_NO", Types.DECIMAL));

        String expected = new String(
                Files.readAllBytes(Paths.get(getClass().getResource(EXPECTED_SQL).toURI())), StandardCharsets.UTF_8);

        assertThat(normalize(creator.create(tableInfo))).isEqualTo(normalize(expected));
    }

    @Test
    @DisplayName("列がない場合は例外を投げる")
    void rejectsEmptyColumns() {
        assertThatThrownBy(() -> creator.create(tableInfo())).isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * 桁揃えの空白、空行、改行コードの差を無視する。
     * 行コメントが後続の処理を巻き込んでいないことも検証するため、行の区切りは残す。
     */
    private static List<String> normalize(String sql) {
        return Arrays.stream(sql.split("\\R"))
                .map(line -> line.trim().replaceAll("\\s+", " "))
                .filter(line -> !line.isEmpty())
                .collect(Collectors.toList());
    }

    private static MetaTableInfo tableInfo(ColumnInfo... columns) {
        MetaTableInfo tableInfo = new MetaTableInfo();
        tableInfo.setTableName("SAMPLEPAY_RES_T");
        tableInfo.setColumnList(Arrays.asList(columns));
        return tableInfo;
    }

    private static ColumnInfo column(String name, int dataType) {
        ColumnInfo column = new ColumnInfo();
        column.setColumnName(name);
        column.setDataType(dataType);
        return column;
    }
}
