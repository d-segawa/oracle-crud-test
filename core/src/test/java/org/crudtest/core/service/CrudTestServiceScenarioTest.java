package org.crudtest.core.service;

import org.crudtest.core.repository.DataBaseAssessor;
import org.crudtest.core.repository.OracleRepository;
import org.crudtest.core.service.logic.OracleMetaDataCreator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 実際にDBに接続してトリガーを生成しinsert/update/deleteを実行して、
 * 結果をExcelに出力、最後にトリガーのDROPまで一連の処理を実行する
 */
public class CrudTestServiceScenarioTest {

    private static final String TABLE_NAME = "SAMPLEPAY_RES_T";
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
        /* TODO 1
         ここでcreateメソッドで作成される想定のOracleオブジェクト一式が
         作成されていることを実際にDatabaseに接続して確認する
         DataBaseAssessorクラスを使用してDataBaseに接続する
        */
        /*
          Oracleオブジェクトが作成されていることが確認できたら、実際にデータを登録してトリガーの動作を確認する
          複数スレッドで同時にUPDATEした場合に、NEWとOLDが隣り合ってExcelに出力されることを確認したいので以下の条件で登録する
          3スレッドで5件ずつ、INSERT, UPDATE, DELETEを実行する
        */
        multithreadPrepairDB();

        //  Excelファイルを出力
        List<String> tableList = new ArrayList<>();
        tableList.add(TABLE_NAME);

        String fileName = String.format("%s_%s.xlsx", "CRUD", formattedSysDate());
        Path filePath = Paths.get("./", fileName);

        excelService.printMultiTable(tableList, filePath);
        /* TODO 3
           出力されたExcelが正しいことを検証する
           insert ,update, deleteの件数が正しいこと
           updateはoldとnewが隣り合って出力されていること
           insertとupdateのデータの内容が正しいこと
        * */

    }

    String formattedSysDate() {
        return DateTimeFormatter.ofPattern("uuuuMMdd_HHmmss").format(LocalDateTime.now());
    }

    /**
     * SAMPLEPAY_RES_Tに対して、3スレッドで5件ずつINSERT, UPDATE, DELETEを実行する。
     * UPDATE同士が同時に実行されるように、全スレッドのINSERT完了後にUPDATE、UPDATE完了後にDELETEを開始する。
     */
    void multithreadPrepairDB() throws Exception {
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
                    String key = String.format("T%d-%02d-%s", threadNo, row, runId);
                    String label = String.format("thread%d row%d", threadNo, row);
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

    // チェック例外JdbcExceptionを投げるために独自に作成
    @FunctionalInterface
    private interface RowOperation {
        int execute(String key, String label) throws Exception;
    }
}
