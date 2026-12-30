CREATE OR REPLACE TRIGGER XX_SAMPLEPAY_RES_T
AFTER INSERT OR UPDATE OR DELETE ON SAMPLEPAY_RES_T
FOR EACH ROW
DECLARE
  ref_id CHAR(17);
  v_data CLOB;

  -- 値を Base64 化して v_data に「項目名:値」を追記する
  -- PL/SQL 内で評価するため RAW/VARCHAR2 は 32767 バイトまで扱える
  -- （SQL 文中で評価すると RAW 2000 バイト上限で 4000 バイト項目がエラーになる）
  PROCEDURE add_item(p_name IN VARCHAR2, p_value IN VARCHAR2) IS
    v_enc VARCHAR2(32767);
  BEGIN
    v_enc := UTL_RAW.CAST_TO_VARCHAR2(
               UTL_ENCODE.BASE64_ENCODE(
                 UTL_I18N.STRING_TO_RAW(NVL(p_value, '<NULL>'))));
    IF v_data IS NULL THEN
      v_data := TO_CLOB(p_name || ':') || v_enc;
    ELSE
      v_data := v_data || TO_CLOB(',' || p_name || ':') || v_enc;
    END IF;
  END add_item;

BEGIN
  IF INSERTING THEN
    ref_id := TO_CHAR(SYSDATE, 'YYYYMMDDHH24MISS') || TO_CHAR(XXX_CRUD_LOG_SEQ.NEXTVAL, 'FM000');

    v_data := NULL;
    add_item('SPS_SAMPLEPAY_SEQ',        :NEW.SPS_SAMPLEPAY_SEQ);
    add_item('MEMO_1',                    :NEW.MEMO_1);
    add_item('MEMO_2',                    :NEW.MEMO_2);
    add_item('MEMO_3',                    :NEW.MEMO_3);
    add_item('MEMO_4',                    :NEW.MEMO_4);
    add_item('INSERT_DATE',               TO_CHAR(:NEW.INSERT_DATE, 'YYYY/MM/DD HH24:MI:SS'));
    add_item('UPDATE_DATE',               TO_CHAR(:NEW.UPDATE_DATE, 'YYYY/MM/DD HH24:MI:SS'));
    add_item('VERSION_NO',                TO_CHAR(:NEW.VERSION_NO));

    INSERT INTO XXX_CRUD_LOG_T
      (ID, TABLE_NAME, CRUD_TYPE, HISTORY_TYPE, DATA, INSERT_DATE, RECODE_TYPE, REFELENCE_ID)
    VALUES
      (ref_id, 'SAMPLEPAY_RES_T', 'INSERT', 'NEW', v_data, SYSDATE, '0', ref_id);
  END IF;

  IF UPDATING THEN
    ref_id := TO_CHAR(SYSDATE, 'YYYYMMDDHH24MISS') || TO_CHAR(XXX_CRUD_LOG_SEQ.NEXTVAL, 'FM000');

    -- 更新前（OLD）
    v_data := NULL;
    add_item('SPS_SAMPLEPAY_SEQ',        :OLD.SPS_SAMPLEPAY_SEQ);
    add_item('MEMO_1',                    :OLD.MEMO_1);
    add_item('MEMO_2',                    :OLD.MEMO_2);
    add_item('MEMO_3',                    :OLD.MEMO_3);
    add_item('MEMO_4',                    :OLD.MEMO_4);
    add_item('INSERT_DATE',               TO_CHAR(:OLD.INSERT_DATE, 'YYYY/MM/DD HH24:MI:SS'));
    add_item('UPDATE_DATE',               TO_CHAR(:OLD.UPDATE_DATE, 'YYYY/MM/DD HH24:MI:SS'));
    add_item('VERSION_NO',                TO_CHAR(:OLD.VERSION_NO));

    INSERT INTO XXX_CRUD_LOG_T
      (ID, TABLE_NAME, CRUD_TYPE, HISTORY_TYPE, DATA, INSERT_DATE, RECODE_TYPE, REFELENCE_ID)
    VALUES
      (ref_id, 'SAMPLEPAY_RES_T', 'UPDATE', 'OLD', v_data, SYSDATE, '0', ref_id);

    -- 更新後（NEW）
    v_data := NULL;
    add_item('SPS_SAMPLEPAY_SEQ',        :NEW.SPS_SAMPLEPAY_SEQ);
    add_item('MEMO_1',                    :NEW.MEMO_1);
    add_item('MEMO_2',                    :NEW.MEMO_2);
    add_item('MEMO_3',                    :NEW.MEMO_3);
    add_item('MEMO_4',                    :NEW.MEMO_4);
    add_item('INSERT_DATE',               TO_CHAR(:NEW.INSERT_DATE, 'YYYY/MM/DD HH24:MI:SS'));
    add_item('UPDATE_DATE',               TO_CHAR(:NEW.UPDATE_DATE, 'YYYY/MM/DD HH24:MI:SS'));
    add_item('VERSION_NO',                TO_CHAR(:NEW.VERSION_NO));

    INSERT INTO XXX_CRUD_LOG_T
      (ID, TABLE_NAME, CRUD_TYPE, HISTORY_TYPE, DATA, INSERT_DATE, RECODE_TYPE, REFELENCE_ID)
    VALUES
      (TO_CHAR(SYSDATE, 'YYYYMMDDHH24MISS') || TO_CHAR(XXX_CRUD_LOG_SEQ.NEXTVAL, 'FM000'), 'SAMPLEPAY_RES_T', 'UPDATE', 'NEW', v_data, SYSDATE, '0', ref_id);
  END IF;

  IF DELETING THEN
    ref_id := TO_CHAR(SYSDATE, 'YYYYMMDDHH24MISS') || TO_CHAR(XXX_CRUD_LOG_SEQ.NEXTVAL, 'FM000');

    v_data := NULL;
    add_item('SPS_SAMPLEPAY_SEQ',        :OLD.SPS_SAMPLEPAY_SEQ);
    add_item('MEMO_1',                    :OLD.MEMO_1);
    add_item('MEMO_2',                    :OLD.MEMO_2);
    add_item('MEMO_3',                    :OLD.MEMO_3);
    add_item('MEMO_4',                    :OLD.MEMO_4);
    add_item('INSERT_DATE',               TO_CHAR(:OLD.INSERT_DATE, 'YYYY/MM/DD HH24:MI:SS'));
    add_item('UPDATE_DATE',               TO_CHAR(:OLD.UPDATE_DATE, 'YYYY/MM/DD HH24:MI:SS'));
    add_item('VERSION_NO',                TO_CHAR(:OLD.VERSION_NO));

    INSERT INTO XXX_CRUD_LOG_T
      (ID, TABLE_NAME, CRUD_TYPE, HISTORY_TYPE, DATA, INSERT_DATE, RECODE_TYPE, REFELENCE_ID)
    VALUES
      (ref_id, 'SAMPLEPAY_RES_T', 'DELETE', 'OLD', v_data, SYSDATE, '0', ref_id);
  END IF;

EXCEPTION
  WHEN OTHERS THEN
    ref_id := TO_CHAR(SYSDATE, 'YYYYMMDDHH24MISS') || TO_CHAR(XXX_CRUD_LOG_SEQ.NEXTVAL, 'FM000');
    INSERT INTO XXX_CRUD_LOG_T
      (ID, TABLE_NAME, CRUD_TYPE, HISTORY_TYPE, DATA, INSERT_DATE, RECODE_TYPE, ERROR_INFO, REFELENCE_ID)
    VALUES
      (ref_id, 'SAMPLEPAY_RES_T', '******', '***', '******', SYSDATE, '1', DBMS_UTILITY.FORMAT_ERROR_STACK, ref_id);
END;
