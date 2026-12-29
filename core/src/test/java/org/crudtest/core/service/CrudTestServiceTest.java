package org.crudtest.core.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.sql.SQLSyntaxErrorException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.crudtest.core.exception.JdbcException;
import org.crudtest.core.repository.OracleRepository;
import org.crudtest.core.service.logic.OracleMetaDataCreator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * {@link CrudTestService#dropAllTrigger()} のテスト。
 * <p>
 * DBに接続せずに検証するため、{@link OracleRepository} のスタブを
 * コンストラクタで {@link CrudTestService} に渡している。
 */
class CrudTestServiceTest {

    private static final String MNG_TABLE = CrudTestService.MANAGE_TABLE_NAME;

    private static final String TRUNCATE_MNG_TABLE = "TRUNCATE TABLE " + MNG_TABLE;

    private CrudTestService service;

    private StubOracleRepository repository;

    // 実際にDBに繋ぐ場合はこちらを使う
    private OracleRepository realRepository;

    @BeforeEach
    void setUp() {
        repository = new StubOracleRepository();
        realRepository = new OracleRepository();
        service = new CrudTestService(repository, new OracleMetaDataCreator());
    }

    @Nested
    @DisplayName("dropAllTrigger")
    class DropAllTrigger {

        @Test
        @DisplayName("管理テーブルの全トリガーをDROPし、管理テーブルをTRUNCATEして空文字を返す")
        void dropsAllTriggersAndTruncates() {
            repository.triggerNames = Arrays.asList("XX_TABLE_A", "XX_TABLE_B");

            String result = service.dropAllTrigger();

            assertThat(result).isEmpty();
            assertThat(repository.selectedMngTableName).isEqualTo(MNG_TABLE);
            assertThat(repository.executedDdls).containsExactly(
                    "DROP TRIGGER XX_TABLE_A",
                    "DROP TRIGGER XX_TABLE_B",
                    TRUNCATE_MNG_TABLE);
        }

        @Test
        @DisplayName("トリガーが0件の場合はTRUNCATEのみ実行して空文字を返す")
        void noTriggers() {
            repository.triggerNames = new ArrayList<>();

            String result = service.dropAllTrigger();

            assertThat(result).isEmpty();
            assertThat(repository.executedDdls).containsExactly(TRUNCATE_MNG_TABLE);
        }

        @Test
        @DisplayName("管理テーブルが存在しない(ORA-00942)場合は何もせず空文字を返す")
        void manageTableNotExists() {

//            service = new CrudTestService(realRepository, new OracleMetaDataCreator());
            repository.selectException = new JdbcException("table not exists",
                    new SQLSyntaxErrorException("ORA-00942", "42000", 942));

            String result = service.dropAllTrigger();

            assertThat(result).isEmpty();
            assertThat(repository.executedDdls).isEmpty();
        }

        @Test
        @DisplayName("ORA-00942以外のSQLSyntaxErrorExceptionでSELECTが失敗した場合は例外メッセージを返す")
        void selectFailsWithOtherSyntaxError() {
            JdbcException ex = new JdbcException("syntax error",
                    new SQLSyntaxErrorException("ORA-00904", "42000", 904));
            repository.selectException = ex;

            String result = service.dropAllTrigger();

            assertThat(result).isEqualTo(ex.getMessage());
            assertThat(repository.executedDdls).isEmpty();
        }

        @Test
        @DisplayName("SQLSyntaxErrorException以外の原因でSELECTが失敗した場合は例外メッセージを返す")
        void selectFailsWithOtherCause() {
            // エラーコードが942でもSQLSyntaxErrorExceptionでなければ正常終了扱いにしない
            JdbcException ex = new JdbcException("select failed", new SQLException("error", "99999", 942));
            repository.selectException = ex;

            String result = service.dropAllTrigger();

            assertThat(result).isEqualTo(ex.getMessage());
            assertThat(repository.executedDdls).isEmpty();
        }

        @Test
        @DisplayName("トリガーが存在しない(ORA-04080)場合はスキップして残りを処理し、空文字を返す")
        void triggerNotExistsIsSkipped() {
            repository.triggerNames = Arrays.asList("XX_TABLE_A", "XX_TABLE_B", "XX_TABLE_C");
            repository.ddlExceptions.put("DROP TRIGGER XX_TABLE_B",
                    new JdbcException("trigger not exists", new SQLException("ORA-04080", "42000", 4080)));

            String result = service.dropAllTrigger();

            assertThat(result).isEmpty();
            assertThat(repository.executedDdls).containsExactly(
                    "DROP TRIGGER XX_TABLE_A",
                    "DROP TRIGGER XX_TABLE_B",
                    "DROP TRIGGER XX_TABLE_C",
                    TRUNCATE_MNG_TABLE);
        }

        @Test
        @DisplayName("ORA-04080以外のエラーでDROPが失敗した場合は処理を中断して例外メッセージを返す")
        void dropFailsWithOtherError() {
            repository.triggerNames = Arrays.asList("XX_TABLE_A", "XX_TABLE_B", "XX_TABLE_C");
            JdbcException ex = new JdbcException("insufficient privileges",
                    new SQLException("ORA-01031", "42000", 1031));
            repository.ddlExceptions.put("DROP TRIGGER XX_TABLE_B", ex);

            String result = service.dropAllTrigger();

            assertThat(result).isEqualTo(ex.getMessage());
            // 失敗したトリガー以降のDROPとTRUNCATEは実行されない
            assertThat(repository.executedDdls).containsExactly(
                    "DROP TRIGGER XX_TABLE_A",
                    "DROP TRIGGER XX_TABLE_B");
        }

        @Test
        @DisplayName("原因がSQLExceptionでないエラーでDROPが失敗した場合は例外メッセージを返す")
        void dropFailsWithNonSqlCause() {
            repository.triggerNames = Arrays.asList("XX_TABLE_A");
            JdbcException ex = new JdbcException(new IllegalStateException("unexpected"));
            repository.ddlExceptions.put("DROP TRIGGER XX_TABLE_A", ex);

            String result = service.dropAllTrigger();

            assertThat(result).isEqualTo(ex.getMessage());
            assertThat(repository.executedDdls).containsExactly("DROP TRIGGER XX_TABLE_A");
        }

        @Test
        @DisplayName("管理テーブルのTRUNCATEに失敗した場合は例外メッセージを返す")
        void truncateFails() {
            repository.triggerNames = Arrays.asList("XX_TABLE_A");
            JdbcException ex = new JdbcException("truncate failed", new SQLException("error", "99999", 1));
            repository.ddlExceptions.put(TRUNCATE_MNG_TABLE, ex);

            String result = service.dropAllTrigger();

            assertThat(result).isEqualTo(ex.getMessage());
            assertThat(repository.executedDdls).containsExactly(
                    "DROP TRIGGER XX_TABLE_A",
                    TRUNCATE_MNG_TABLE);
        }
    }

    /**
     * DBにアクセスせず、呼び出し内容を記録する {@link OracleRepository} のスタブ。
     */
    static class StubOracleRepository extends OracleRepository {

        List<String> triggerNames = new ArrayList<>();

        JdbcException selectException;

        String selectedMngTableName;

        final Map<String, JdbcException> ddlExceptions = new HashMap<>();

        final List<String> executedDdls = new ArrayList<>();

        @Override
        public List<String> selectAllTriggerName(String mngTableName) throws JdbcException {
            selectedMngTableName = mngTableName;
            if (selectException != null) {
                throw selectException;
            }
            return triggerNames;
        }

        @Override
        public void executeDdl(String ddl) throws JdbcException {
            executedDdls.add(ddl);
            JdbcException ex = ddlExceptions.get(ddl);
            if (ex != null) {
                throw ex;
            }
        }
    }
}
