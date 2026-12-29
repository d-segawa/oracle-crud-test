package org.crudtest.core.service;

import java.sql.SQLException;
import java.sql.SQLSyntaxErrorException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.crudtest.core.exception.JdbcException;
import org.crudtest.core.properties.ApplicationProperties;
import org.crudtest.core.repository.DataBaseAssessor;
import org.crudtest.core.repository.OracleRepository;
import org.crudtest.core.service.bean.MetaTableInfo;
import org.crudtest.core.service.logic.DDL;
import org.crudtest.core.service.logic.OracleMetaDataCreator;
import org.crudtest.core.service.logic.OracleTriggerCreator;
import org.crudtest.core.log.AppLogger;

public class CrudTestService {

    private static final AppLogger log = AppLogger.getLogger(CrudTestService.class);

    final OracleRepository oracleRepository;

    final OracleMetaDataCreator oracleMetaDataCreator;

    public static final String SCHEMA = ApplicationProperties.DB_USER.getValue().toUpperCase();

    public static final String LOG_TABLE_NAME = ApplicationProperties.LOG_TABLE_NAME.getValue();

    public static final String TRIGGER_PREFIX = ApplicationProperties.TRIGGER_NAME_PRIFIX.getValue();

    public static final String LOG_TABLE_SEQ_NAME = ApplicationProperties.LOG_SEQ_NAME.getValue();

    public static final String MANAGE_TABLE_NAME = ApplicationProperties.MANAGE_TABLE_NAME.getValue();

    public CrudTestService() {
        this(new OracleRepository(), new OracleMetaDataCreator());
    }

    CrudTestService(OracleRepository oracleRepository, OracleMetaDataCreator oracleMetaDataCreator) {
        this.oracleRepository = oracleRepository;
        this.oracleMetaDataCreator = oracleMetaDataCreator;
    }

    public String create(String tableName) {
        if (tableName == null || tableName.length() == 0) {
            return "テーブル名を入力してください";
        }

        try {
            createLogSequenceNonExists();
            createLogTableNonExists();
            createMangageTableNonExists();

            String upperTableName = tableName.toUpperCase();

            List<String> allTriggerNames = oracleRepository.selectAllTriggerName(MANAGE_TABLE_NAME);

            for (String tname : allTriggerNames) {
                if (tname.endsWith(upperTableName)) {
                    return "既に作成されています";
                }
            }

            if (!existsTable(upperTableName)) {
                return "存在しないテーブルが指定されました";
            }

            createTrigger(upperTableName);
            String triggerName = TRIGGER_PREFIX + upperTableName;
            oracleRepository.insertManageTable(triggerName);

        } catch (Exception e) {
            log.error("Error occurred create trigger.", e);
            return "エラーが発生しました。 : " + e.getMessage();
        }

        return "";
    }

    public List<String> selectCreatedTriggerTableName() {
        try {
            return oracleRepository.selectAllTriggerName(MANAGE_TABLE_NAME).stream().map(triggerName -> {
                return triggerName.substring(TRIGGER_PREFIX.length());
            }).collect(Collectors.toList());
        } catch (Exception e) {
            log.error("Error occurred select all trigger.", e);
            return new ArrayList<>();
        }
    }

    public String dropAllTrigger() {

        List<String> allTriggerNames;

        try {
            allTriggerNames = oracleRepository.selectAllTriggerName(MANAGE_TABLE_NAME);
        } catch (JdbcException e) {
            if (e.getCause() instanceof SQLSyntaxErrorException) {
                SQLSyntaxErrorException se = (SQLSyntaxErrorException)e.getCause();
                if (942 == se.getErrorCode()){
                    //ORA-00942: table or view does not existの場合は、初回実行を考慮して正常終了にする
                    log.info(String.format("ORA-00942: table or view does not exist %s", MANAGE_TABLE_NAME));
                    return "";// 正常終了
                }
            }
            log.error("Error occurred select manage_table.", e);
            return e.getMessage();
        }

        for (String trigger : allTriggerNames) {
            try {
                oracleRepository.executeDdl(DDL.dropTrigger(trigger));
            } catch (JdbcException je) {
                if (je.getCause() instanceof SQLException) {
                    SQLException se = (SQLException) je.getCause();
                    if (4080 == se.getErrorCode()) {
                        //ORA-04080：トリガーが存在しないの場合は、無視する
                        log.warn(String.format("ORA-04080: トリガー%sが存在しません。", trigger), se);
                        continue;
                    }
                }
                log.error("Error occurred drop trigger.", je);
                return je.getMessage();
            }
        }

        try {
            oracleRepository.executeDdl("TRUNCATE TABLE " + MANAGE_TABLE_NAME);
        } catch (JdbcException e) {
            log.error("Error occurred truncate manage_table.", e);
            return e.getMessage();
        }

        return "";
    }

    public void truncateLogTable() {
        try {
            oracleRepository.executeDdl("TRUNCATE TABLE " + LOG_TABLE_NAME);
        } catch (JdbcException e) {
            log.error("Error occurred truncate log table.", e);
        }
    }

    public boolean existsLogTable() {
        try {
            return oracleRepository.existsTable(LOG_TABLE_NAME);
        } catch (JdbcException e) {
            log.error("Error occurred exists table", e);
            return false;
        }
    }

    public boolean existsMngTable() {
        try {
            return oracleRepository.existsTable(MANAGE_TABLE_NAME);
        } catch (JdbcException e) {
            log.error("Error occurred exists table", e);
            return false;
        }
    }

    public void dropObject() {
        try {
            dropLogSequence();
            dropLogTable();
            dropMangageTable();
        } catch (JdbcException e) {
            log.error("Error occurred drop db object", e);
        }
    }

    public int deleteLogsTable(String tableName) {
        try {
            return oracleRepository.deleteLog(LOG_TABLE_NAME, tableName);
        } catch (JdbcException e) {
            log.error("Error occurred drop db object", e);
            throw new RuntimeException(e);
        }
    }

    protected void createTrigger(String tableName) throws JdbcException {

        MetaTableInfo metaTableInfo = DataBaseAssessor.getMetaData(
                oracleMetaDataCreator.create(SCHEMA, tableName));

        String triggerName = TRIGGER_PREFIX + tableName;

        OracleTriggerCreator oracleTriggerCreator = new OracleTriggerCreator(triggerName,
                LOG_TABLE_NAME);
        String createdTriggerDdl = oracleTriggerCreator.create(metaTableInfo);
        oracleRepository.executeDdl(createdTriggerDdl);
    }

    protected void createMangageTableNonExists() throws JdbcException {
        if (!oracleRepository.existsTable(MANAGE_TABLE_NAME)) {
            String createdDdl = DDL
                    .createManagementTable(MANAGE_TABLE_NAME);
            oracleRepository.executeDdl(createdDdl);
        }
    }

    protected boolean existsTable(String tableName) throws JdbcException {
        return oracleRepository.existsTable(tableName);
    }

    protected void createLogTableNonExists() throws JdbcException {
        if (!oracleRepository.existsTable(LOG_TABLE_NAME)) {
            String createdDdl = DDL
                    .createLogTable(LOG_TABLE_NAME);
            oracleRepository.executeDdl(createdDdl);

            String indexDdl = DDL
                    .createLogTableIndex(LOG_TABLE_NAME);
            oracleRepository.executeDdl(indexDdl);
        }
    }

    protected void createLogSequenceNonExists() throws JdbcException {
        if (!oracleRepository.existsSequence(LOG_TABLE_SEQ_NAME)) {
            String createdDdl = DDL.createSeq(LOG_TABLE_SEQ_NAME);
            oracleRepository.executeDdl(createdDdl);
        }
    }

    protected void dropLogSequence() throws JdbcException {
        if (oracleRepository.existsSequence(LOG_TABLE_SEQ_NAME)) {
            String createdDdl = DDL.dropSequence(LOG_TABLE_SEQ_NAME);
            oracleRepository.executeDdl(createdDdl);
        }
    }

    protected void dropLogTable() throws JdbcException {
        if (oracleRepository.existsTable(LOG_TABLE_NAME)) {
            String createdDdl = DDL
                    .dropTable(LOG_TABLE_NAME);
            oracleRepository.executeDdl(createdDdl);
        }
    }

    protected void dropMangageTable() throws JdbcException {
        if (oracleRepository.existsTable(MANAGE_TABLE_NAME)) {
            String createdDdl = DDL
                    .dropTable(MANAGE_TABLE_NAME);
            oracleRepository.executeDdl(createdDdl);
        }
    }

}
