package com.sol.solchat.repository;

import org.hibernate.resource.jdbc.spi.StatementInspector;

import java.util.ArrayList;
import java.util.List;

/**
 * 테스트에서 실행된 SQL을 수집하기 위한 StatementInspector.
 * Surefire 기본값은 같은 JVM에서 테스트를 순차 실행하므로, 스레드별 목록으로 수집한다.
 */
public class SqlCaptureInspector implements StatementInspector {

    private static final ThreadLocal<List<String>> SQLS = ThreadLocal.withInitial(ArrayList::new);

    public static void clear() {
        SQLS.get().clear();
    }

    public static List<String> snapshot() {
        return new ArrayList<>(SQLS.get());
    }

    @Override
    public String inspect(String sql) {
        SQLS.get().add(sql);
        return sql;
    }
}
