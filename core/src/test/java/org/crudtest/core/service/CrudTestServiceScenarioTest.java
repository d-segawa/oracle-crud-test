package org.crudtest.core.service;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.crudtest.core.repository.DataBaseAssessor;
import org.crudtest.core.repository.OracleRepository;
import org.crudtest.core.service.logic.DDL;
import org.crudtest.core.service.logic.OracleMetaDataCreator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 実際にDBに接続してトリガーを生成しinsert/update/deleteを実行して、
 * 結果をExcelに出力、最後にトリガーのDROPまで一連の処理を実行する
 */
public class CrudTestServiceScenarioTest {

    private static final String TABLE_NAME = "SAMPLEPAY_RES_T";
    private static final String TRIGGER_NAME = CrudTestService.TRIGGER_PREFIX + TABLE_NAME;
    private static final int THREAD_COUNT = 3;
    private static final int ROWS_PER_THREAD = 5;

    private static final String INSERT_SQL = "INSERT INTO SAMPLEPAY_RES_T "
            + "(SPS_SAMPLEPAY_SEQ, MEMO_1, MEMO_2, MEMO_3, MEMO_4, INSERT_DATE, UPDATE_DATE, VERSION_NO) "
            + "VALUES (?, ?, ?, ?, ?, SYSDATE, SYSDATE, 1)";
    private static final String UPDATE_SQL = "UPDATE SAMPLEPAY_RES_T "
            + "SET MEMO_1 = ?, UPDATE_DATE = SYSDATE, VERSION_NO = VERSION_NO + 1 "
            + "WHERE SPS_SAMPLEPAY_SEQ = ?";
    private static final String DELETE_SQL = "DELETE FROM SAMPLEPAY_RES_T WHERE SPS_SAMPLEPAY_SEQ = ?";

    private CrudTestService service;
    private ExcelPrintService excelService;

    @BeforeEach
    void setUp() {
        service = new CrudTestService(new OracleRepository(), new OracleMetaDataCreator());
        excelService = new ExcelPrintService();
    }

    @Test
    void case1() throws Exception {
        /*
         前提
         SAMPLEPAY_RES_Tのテーブル構成は、task/CREATE_SAMPLEPAY_RES_T.sqlを参照
         testスキーマには既にテーブル作成済み
        */
        service.create(TABLE_NAME);
        // createメソッドで作成される想定のOracleオブジェクト一式が作成されていることを確認する
        assertOracleObjectsCreated();
        /*
          3スレッドで5件ずつ、INSERT, UPDATE, DELETEを実行する
        */
        String runId = multithreadPrepairDB();

        //  Excelファイルを出力
        List<String> tableList = new ArrayList<>();
        tableList.add(TABLE_NAME);

        String fileName = String.format("%s_%s.xlsx", "CRUD", formattedSysDate());
        Path filePath = Paths.get("./", fileName);

        excelService.printMultiTable(tableList, filePath);

        // 出力されたExcelが正しいことを検証する
        assertExcel(filePath, runId);

        // 全てdropする
        service.dropAllTrigger();
        service.dropObject();
    }

    /**
     * VARCHAR2(4000)の全項目に4000バイトの値を入れても、ORA-01489などのエラーにならず、値が欠けずに記録されること
     */
    @Test
    void case2_maxLengthValues() throws Exception {
        assertThat(service.create(TABLE_NAME)).isEmpty();
        try {
            // 以前の実行のエラーログが残っていても影響を受けないように、増えていないことを確認する
            int errorLogsBefore = countErrorLogs();
            String runId = DateTimeFormatter.ofPattern("ddHHmmss").format(LocalDateTime.now());
            String key = "MAX-" + runId;
            String memo1 = repeat("a", 4000);
            // UTF-8で3バイトの文字 1333文字 + 1バイトの文字 1文字 = 4000バイト
            String memo2 = repeat("あ", 1333) + "b";
            String memo3 = repeat("c", 4000);
            String memo4 = repeat("d", 4000);
            String updatedMemo1 = repeat("z", 4000);

            assertThat(DataBaseAssessor.executeUpdate(INSERT_SQL, ps -> {
                ps.setString(1, key);
                ps.setString(2, memo1);
                ps.setString(3, memo2);
                ps.setString(4, memo3);
                ps.setString(5, memo4);
            })).isEqualTo(1);
            assertThat(DataBaseAssessor.executeUpdate(UPDATE_SQL, ps -> {
                ps.setString(1, updatedMemo1);
                ps.setString(2, key);
            })).isEqualTo(1);
            assertThat(DataBaseAssessor.executeUpdate(DELETE_SQL, ps -> ps.setString(1, key))).isEqualTo(1);

            //  Excelファイルを出力(case1のファイルと重複しない名前にする)
            Path filePath = Paths.get("./", String.format("%s_%s.xlsx", "CRUD_MAX", formattedSysDate()));
            excelService.printMultiTable(Collections.singletonList(TABLE_NAME), filePath);

            // トリガー内のエラーはDMLの例外にならず、RECODE_TYPE='1'のログとして記録される
            assertThat(countErrorLogs()).as("エラーログの件数").isEqualTo(errorLogsBefore);

            // 出力されたExcelに、値が欠けずに記録されていることを検証する
            assertThat(filePath).exists();
            List<ExcelColumn> columns = readExcel(filePath);
            assertExcelMemos(columns, runId, key, "INSERT", "NEW", memo1, memo2, memo3, memo4);
            assertExcelMemos(columns, runId, key, "UPDATE", "OLD", memo1, memo2, memo3, memo4);
            assertExcelMemos(columns, runId, key, "UPDATE", "NEW", updatedMemo1, memo2, memo3, memo4);
            assertExcelMemos(columns, runId, key, "DELETE", "OLD", updatedMemo1, memo2, memo3, memo4);
        } finally {
            service.dropAllTrigger();
            service.dropObject();
        }
    }

    /** Excelに指定した主キーの列が1件だけあり、MEMO_1〜4が期待値と一致することを検証する */
    private static void assertExcelMemos(List<ExcelColumn> columns, String runId, String key, String crudType,
            String historyType, String... memos) {
        Map<String, ExcelColumn> found = findColumns(columns, crudType, historyType, runId);
        assertThat(found.keySet()).as("%s %s", crudType, historyType).containsExactly(key);
        for (int i = 0; i < memos.length; i++) {
            String column = "MEMO_" + (i + 1);
            assertThat(found.get(key).data.get(column)).as("%s %s %s", crudType, historyType, column)
                    .isEqualTo(memos[i]);
        }
    }

    private int countErrorLogs() throws Exception {
        return count("SELECT COUNT(*) FROM " + CrudTestService.LOG_TABLE_NAME
                + " WHERE TABLE_NAME = ? AND RECODE_TYPE = '1'", TABLE_NAME);
    }

    private static String repeat(String value, int count) {
        return String.join("", Collections.nCopies(count, value));
    }

    String formattedSysDate() {
        return DateTimeFormatter.ofPattern("uuuuMMdd_HHmmss").format(LocalDateTime.now());
    }

    /**
     * SAMPLEPAY_RES_Tに対して、3スレッドで5件ずつINSERT, UPDATE, DELETEを実行する。
     * UPDATE同士が同時に実行されるように、全スレッドのINSERT完了後にUPDATE、UPDATE完了後にDELETEを開始する。
     *
     * @return 今回登録したデータの主キーの末尾に付けた値
     */
    String multithreadPrepairDB() throws Exception {
        // 前回の実行が途中で失敗してデータが残っていても、主キーが重複しないようにする
        String runId = DateTimeFormatter.ofPattern("ddHHmmss").format(LocalDateTime.now());

        ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT);
        try {
            runConcurrently(executor, runId, (key, label) ->
                    DataBaseAssessor.executeUpdate(INSERT_SQL, ps -> {
                        ps.setString(1, key);
                        ps.setString(2, label + " INSERT");
                        ps.setString(3, "MEMO_2");
                        ps.setString(4, "MEMO_3");
                        ps.setString(5, "MEMO_4");
                    }));

            runConcurrently(executor, runId, (key, label) ->
                    DataBaseAssessor.executeUpdate(UPDATE_SQL, ps -> {
                        ps.setString(1, label + " UPDATE");
                        ps.setString(2, key);
                    }));

            runConcurrently(executor, runId, (key, label) ->
                    DataBaseAssessor.executeUpdate(DELETE_SQL, ps -> ps.setString(1, key)));
        } finally {
            executor.shutdownNow();
        }
        return runId;
    }

    /**
     * 全スレッドで同時に開始し、各スレッドが担当する行に1件ずつoperationを実行して、全スレッドの完了を待つ
     */
    private void runConcurrently(ExecutorService executor, String runId, RowOperation operation) throws Exception {
        CyclicBarrier startBarrier = new CyclicBarrier(THREAD_COUNT);
        List<Callable<Void>> tasks = new ArrayList<>();

        // taskを作成する
        for (int t = 1; t <= THREAD_COUNT; t++) {
            int threadNo = t;
            tasks.add(() -> {
                // startBarrierで各スレッドが揃うまで10秒待つ
                startBarrier.await(10, TimeUnit.SECONDS);
                for (int row = 1; row <= ROWS_PER_THREAD; row++) {
                    // SPS_SAMPLEPAY_SEQはVARCHAR2(14)
                    // runIdを元にしてkeyを作成して、ラムダに渡している
                    String key = createKey(threadNo, row, runId);
                    String label = createLabel(threadNo, row);
                    assertThat(operation.execute(key, label)).as(key).isEqualTo(1);
                }
                return null;
            });
        }
        // ここでtaskを実行する
        for (Future<Void> future : executor.invokeAll(tasks)) {
            // スレッド内で発生した例外をテストの失敗として伝播させる
            future.get();
        }
    }

    private static String createKey(int threadNo, int row, String runId) {
        return String.format("T%d-%02d-%s", threadNo, row, runId);
    }

    private static String createLabel(int threadNo, int row) {
        return String.format("thread%d row%d", threadNo, row);
    }

    private void assertOracleObjectsCreated() throws Exception {
        String logTable = CrudTestService.LOG_TABLE_NAME;
        String manageTable = CrudTestService.MANAGE_TABLE_NAME;

        assertObjectValid("SEQUENCE", CrudTestService.LOG_TABLE_SEQ_NAME);
        assertObjectValid("TABLE", logTable);
        assertObjectValid("INDEX", logTable + "_PK");
        assertObjectValid("INDEX", logTable + "_IND");
        assertObjectValid("TABLE", manageTable);
        assertObjectValid("INDEX", manageTable + "_PK");
        // コンパイルエラーのトリガーはSTATUSがINVALIDになる
        assertObjectValid("TRIGGER", TRIGGER_NAME);

        int enabledTriggers = count("SELECT COUNT(*) FROM USER_TRIGGERS "
                + "WHERE TRIGGER_NAME = ? AND TABLE_NAME = ? AND STATUS = 'ENABLED'", TRIGGER_NAME, TABLE_NAME);
        assertThat(enabledTriggers).as("有効なトリガー %s", TRIGGER_NAME).isEqualTo(1);

        int managedTriggers = count("SELECT COUNT(*) FROM " + manageTable + " WHERE TRIGGER_NAME = ?", TRIGGER_NAME);
        assertThat(managedTriggers).as("管理テーブルに登録されたトリガー %s", TRIGGER_NAME).isEqualTo(1);
    }

    private void assertObjectValid(String type, String name) throws Exception {
        int count = count("SELECT COUNT(*) FROM USER_OBJECTS "
                + "WHERE OBJECT_TYPE = ? AND OBJECT_NAME = ? AND STATUS = 'VALID'", type, name);
        assertThat(count).as("%s %s", type, name).isEqualTo(1);
    }

    private int count(String sql, String... params) throws Exception {
        return DataBaseAssessor.<Integer>execute(sql, ps -> {
            for (int i = 0; i < params.length; i++) {
                ps.setString(i + 1, params[i]);
            }
        }, rs -> {
            rs.next();
            return rs.getInt(1);
        });
    }

    /**
     * Excelの内容を検証する。
     * 以前の実行のログが残っていても影響を受けないように、主キーの末尾がrunIdの列だけを対象にする。
     */
    private void assertExcel(Path filePath, String runId) throws Exception {
        // printMultiTableは例外をログに出力するだけなので、ファイルが作成されたことを先に確認する
        assertThat(filePath).exists();
        List<ExcelColumn> columns = readExcel(filePath);

        Map<String, ExcelColumn> inserts = findColumns(columns, "INSERT", "NEW", runId);
        Map<String, ExcelColumn> updateOlds = findColumns(columns, "UPDATE", "OLD", runId);
        Map<String, ExcelColumn> updateNews = findColumns(columns, "UPDATE", "NEW", runId);
        Map<String, ExcelColumn> deletes = findColumns(columns, "DELETE", "OLD", runId);

        // INSERT, UPDATE, DELETEの件数が正しいこと
        List<String> expectedKeys = new ArrayList<>();
        for (int t = 1; t <= THREAD_COUNT; t++) {
            for (int row = 1; row <= ROWS_PER_THREAD; row++) {
                expectedKeys.add(createKey(t, row, runId));
            }
        }
        assertThat(inserts.keySet()).as("INSERT").containsExactlyInAnyOrderElementsOf(expectedKeys);
        assertThat(updateOlds.keySet()).as("UPDATE OLD").containsExactlyInAnyOrderElementsOf(expectedKeys);
        assertThat(updateNews.keySet()).as("UPDATE NEW").containsExactlyInAnyOrderElementsOf(expectedKeys);
        assertThat(deletes.keySet()).as("DELETE").containsExactlyInAnyOrderElementsOf(expectedKeys);

        for (int t = 1; t <= THREAD_COUNT; t++) {
            for (int row = 1; row <= ROWS_PER_THREAD; row++) {
                String key = createKey(t, row, runId);
                String label = createLabel(t, row);
                ExcelColumn insert = inserts.get(key);
                ExcelColumn updateOld = updateOlds.get(key);
                ExcelColumn updateNew = updateNews.get(key);

                // UPDATEはOLDのすぐ右の列に、同じ行のNEWが出力されていること
                assertThat(updateNew.index).as("%s UPDATE NEWの列位置", key).isEqualTo(updateOld.index + 1);

                // INSERTのデータの内容が正しいこと
                String insertDate = insert.data.get("INSERT_DATE");
                assertThat(insertDate).as("%s INSERT_DATE", key)
                        .matches("\\d{4}/\\d{2}/\\d{2} \\d{2}:\\d{2}:\\d{2}");
                assertThat(insert.data).as("%s INSERT", key)
                        .isEqualTo(expectedData(key, label + " INSERT", insertDate, insertDate, "1"));

                // UPDATEのデータの内容が正しいこと(OLDはINSERTした内容と一致する)
                assertThat(updateOld.data).as("%s UPDATE OLD", key).isEqualTo(insert.data);
                String updateDate = updateNew.data.get("UPDATE_DATE");
                assertThat(updateDate).as("%s UPDATE_DATE", key)
                        .matches("\\d{4}/\\d{2}/\\d{2} \\d{2}:\\d{2}:\\d{2}")
                        .isGreaterThanOrEqualTo(insertDate);
                assertThat(updateNew.data).as("%s UPDATE NEW", key)
                        .isEqualTo(expectedData(key, label + " UPDATE", insertDate, updateDate, "2"));
            }
        }
    }

    private static Map<String, String> expectedData(String key, String memo1, String insertDate, String updateDate,
            String versionNo) {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("SPS_SAMPLEPAY_SEQ", key);
        data.put("MEMO_1", memo1);
        data.put("MEMO_2", "MEMO_2");
        data.put("MEMO_3", "MEMO_3");
        data.put("MEMO_4", "MEMO_4");
        data.put("INSERT_DATE", insertDate);
        data.put("UPDATE_DATE", updateDate);
        data.put("VERSION_NO", versionNo);
        return data;
    }

    /** 条件に一致する列を、主キーをキーにしたMapで返す。同じ主キーの列が複数あれば例外になる */
    private static Map<String, ExcelColumn> findColumns(List<ExcelColumn> columns, String crudType,
            String historyType, String runId) {
        return columns.stream()
                .filter(c -> crudType.equals(c.crudType) && historyType.equals(c.historyType))
                .filter(c -> c.key().endsWith("-" + runId))
                .collect(Collectors.toMap(ExcelColumn::key, c -> c));
    }

    /**
     * Excelを読み込む。1行目:テーブル名、2行目:CRUD種別、3行目:OLD/NEW、4行目以降:データ(A列は項目名)
     */
    private static List<ExcelColumn> readExcel(Path filePath) throws Exception {
        try (Workbook book = WorkbookFactory.create(filePath.toFile(), null, true)) {
            Sheet sheet = book.getSheet(TABLE_NAME);
            assertThat(sheet).as("シート %s", TABLE_NAME).isNotNull();
            assertThat(sheet.getPhysicalNumberOfRows()).as("行数").isGreaterThan(3);
            assertThat(cellValue(sheet, 0, 0)).isEqualTo(TABLE_NAME);

            List<ExcelColumn> columns = new ArrayList<>();
            String crudType = "";
            Row historyRow = sheet.getRow(2);
            for (int col = 1; col < historyRow.getLastCellNum(); col++) {
                // UPDATEの見出しはOLDとNEWの2列が結合されていて、NEW側のセルは空になる
                String header = cellValue(sheet, 1, col);
                if (!header.isEmpty()) {
                    crudType = header;
                }
                Map<String, String> data = new LinkedHashMap<>();
                for (int row = 3; row <= sheet.getLastRowNum(); row++) {
                    data.put(cellValue(sheet, row, 0), cellValue(sheet, row, col));
                }
                columns.add(new ExcelColumn(col, crudType, cellValue(sheet, 2, col), data));
            }
            return columns;
        }
    }

    private static String cellValue(Sheet sheet, int row, int col) {
        return sheet.getRow(row).getCell(col).getStringCellValue();
    }

    /** Excelの1列分(ログ1件分)のデータ */
    private static class ExcelColumn {
        final int index;
        final String crudType;
        final String historyType;
        final Map<String, String> data;

        ExcelColumn(int index, String crudType, String historyType, Map<String, String> data) {
            this.index = index;
            this.crudType = crudType;
            this.historyType = historyType;
            this.data = data;
        }

        String key() {
            return data.get("SPS_SAMPLEPAY_SEQ");
        }
    }

    // チェック例外JdbcExceptionを投げるために独自に作成
    @FunctionalInterface
    private interface RowOperation {
        int execute(String key, String label) throws Exception;
    }
}
