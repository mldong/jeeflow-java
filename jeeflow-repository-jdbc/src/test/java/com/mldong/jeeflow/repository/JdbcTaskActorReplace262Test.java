package com.mldong.jeeflow.repository;

import com.mldong.jeeflow.Configuration;
import com.mldong.jeeflow.domain.ProcessTask;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.sql.DataSource;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * issues/262 离线 SQL 形状单测（H2 + 记录型 DataSource 代理）：{@code saveTaskActors} 不得在二级索引
 * {@code idx_process_task_actor_ptid} 上无条件 DELETE。
 *
 * <p>与 jeeflow-python/tests/test_task_actor_replace_i262.py 同口径：① 无既有参与者行时一条 DELETE 都
 * 不发；② 有行时按主键 {@code id IN (...)} 删，不再出现 {@code WHERE process_task_id = ?}；③ 读主键的
 * SELECT 是普通一致性读（无 FOR UPDATE）；④ 覆写语义不变（新集合替换旧行、不碰别的任务）。</p>
 */
public class JdbcTaskActorReplace262Test {

    private JdbcDataSource ds;
    private List<String> sqls;
    private JdbcProcessRepository repo;

    @Before
    public void setUp() throws Exception {
        ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:jeeflow_i262_replace_test;MODE=MySQL;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        String ddl = new String(Files.readAllBytes(
                Paths.get("src/test/resources/schema-h2.sql")), StandardCharsets.UTF_8);
        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            for (String sql : ddl.split(";")) {
                String trimmed = sql.trim();
                if (!trimmed.isEmpty()) stmt.execute(trimmed);
            }
            for (String t : new String[]{"wf_process_task_actor", "wf_process_task"}) {
                stmt.execute("DELETE FROM " + t);
            }
        }
        new Configuration(); // 重置并初始化 ServiceContext（toJson 等 SPI 查找需要）
        sqls = Collections.synchronizedList(new ArrayList<String>());
        repo = new JdbcProcessRepository(recording(ds, sqls));
    }

    @After
    public void tearDown() throws Exception {
        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP ALL OBJECTS");
        }
    }

    /** 记录每次 prepareStatement 的 SQL 文本（只记录、全委托真库）。 */
    private static DataSource recording(final DataSource target, final List<String> log) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                        Object res = method.invoke(target, args);
                        if ("getConnection".equals(method.getName()) && res instanceof Connection) {
                            final Connection conn = (Connection) res;
                            return Proxy.newProxyInstance(Connection.class.getClassLoader(),
                                    new Class<?>[]{Connection.class},
                                    new InvocationHandler() {
                                        @Override
                                        public Object invoke(Object p, Method m, Object[] a) throws Throwable {
                                            if ("prepareStatement".equals(m.getName()) && a != null
                                                    && a.length > 0) {
                                                log.add(String.valueOf(a[0]));
                                            }
                                            return m.invoke(conn, a);
                                        }
                                    });
                        }
                        return res;
                    }
                });
    }

    private static ProcessTask task(long taskId, String... actors) {
        ProcessTask t = ProcessTask.create(taskId, "i262-task", "i262-task", null, null, null,
                Arrays.asList(actors), "tester", 0L, true);
        t.setTaskId(taskId);
        return t;
    }

    private List<String> actorRows(long taskId) throws Exception {
        List<String> rows = new ArrayList<>();
        try (Connection conn = ds.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT actor_id FROM wf_process_task_actor WHERE process_task_id = ? ORDER BY id")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) rows.add(rs.getString(1));
            }
        }
        return rows;
    }

    private List<String> recorded(String prefix) {
        List<String> out = new ArrayList<>();
        synchronized (sqls) {
            for (String s : sqls) {
                if (s.trim().toUpperCase().startsWith(prefix)) out.add(s);
            }
        }
        return out;
    }

    @Test
    public void saveTask_zeroExistingRows_issuesNoDelete() throws Exception {
        long taskId = 990001L;
        repo.saveTask(task(taskId, "u1", "u2"));
        List<String> dels = recorded("DELETE");
        assertTrue("零既有行仍发了 DELETE ⇒ 会取 gap 锁: " + dels, dels.isEmpty());
        assertEquals(Arrays.asList("u1", "u2"), actorRows(taskId));
    }

    @Test
    public void updateTask_existingRows_deletesByPrimaryKeyIn() throws Exception {
        long taskId = 990002L;
        repo.saveTask(task(taskId, "u1", "u2"));
        sqls.clear();

        repo.updateTask(task(taskId, "u3"));

        List<String> dels = recorded("DELETE");
        assertEquals("有 2 行既有参与者应恰好发 1 条 DELETE: " + dels, 1, dels.size());
        String d = dels.get(0);
        assertTrue("DELETE 必须按主键收敛，实得: " + d, d.contains("id IN"));
        assertFalse("二级索引上的整段删除会留 gap 锁（issues/262 根因），实得: " + d,
                d.contains("WHERE process_task_id = ?"));
        assertEquals("IN 列表占位符个数应等于既有行数", 2L,
                d.chars().filter(ch -> ch == '?').count());
        assertEquals(Arrays.asList("u3"), actorRows(taskId));
    }

    @Test
    public void selectIsPlainConsistentRead() throws Exception {
        long taskId = 990003L;
        repo.saveTask(task(taskId, "u1"));
        sqls.clear();

        repo.updateTask(task(taskId, "u2"));

        List<String> sels = new ArrayList<>();
        synchronized (sqls) {
            for (String s : sqls) {
                if (s.trim().toUpperCase().startsWith("SELECT") && s.contains("wf_process_task_actor")) {
                    sels.add(s);
                }
            }
        }
        assertEquals("应恰好有 1 条读参与者主键的 SELECT", 1, sels.size());
        assertFalse("加锁读会自己造出等待，违背本修法初衷", sels.get(0).toUpperCase().contains("FOR UPDATE"));
    }

    @Test
    public void updateTask_replacesTwice_andLeavesOtherTaskUntouched() throws Exception {
        long taskA = 990004L;
        long taskB = 990005L;
        repo.saveTask(task(taskA, "a1", "a2"));
        repo.saveTask(task(taskB, "b1"));

        repo.updateTask(task(taskA, "a3"));
        repo.updateTask(task(taskA, "a4", "a5"));

        assertEquals(Arrays.asList("a4", "a5"), actorRows(taskA));
        assertEquals(Arrays.asList("b1"), actorRows(taskB));
    }
}
