package com.mldong.jeeflow.repository;

import com.mldong.jeeflow.domain.ProcessInstance;
import com.mldong.jeeflow.domain.ProcessTask;
import com.mldong.jeeflow.domain.FlowData;
import com.mldong.jeeflow.enums.ProcessTaskTypeEnum;
import com.mldong.jeeflow.enums.ProcessTaskPerformTypeEnum;
import com.mldong.jeeflow.json.IJsonProvider;
import com.mldong.jeeflow.core.ServiceContext;
import com.mldong.jeeflow.spi.IProcessRepository;
import com.mldong.jeeflow.util.StringUtils;
import com.mldong.jeeflow.spi.IIdGenerator;
import com.mldong.jeeflow.spi.PageQuery;
import com.mldong.jeeflow.spi.PageResult;

import javax.sql.DataSource;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 纯 JDBC 的工作流仓储实现——零 ORM 依赖
 *
 * <p>使用原版 mldong-boot2 的表结构（wf_* 系列表）。
 * 注入 DataSource 即可对接任意数据库（MySQL / H2 / PostgreSQL 等）。</p>
 *
 * @author mldong
 */
public class JdbcProcessRepository implements IProcessRepository, com.mldong.jeeflow.spi.IInstanceLockRepository {

    private final DataSource dataSource;

    public JdbcProcessRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * 实例级事务排他保护（spec 04 · 并发保护）：对实例行加 SELECT … FOR UPDATE，
     * 锁随最外层事务提交/回滚释放。集成方 DataSource 若为事务感知代理，本查询并入业务事务。
     */
    @Override
    public void lockInstance(Long instanceId) {
        if (instanceId == null) return;
        String sql = "SELECT id FROM wf_process_instance WHERE id = ? FOR UPDATE";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, instanceId);
            try (ResultSet rs = ps.executeQuery()) {
                // 行不存在不新造失败面：调用方既有判据会报"实例不存在"
            }
        } catch (SQLException e) {
            throw new RuntimeException("实例行锁失败", e);
        }
    }

    // ═══ 流程定义 ═══

    @Override
    public ProcessInstance.ProcessDefine findDefineById(Long defineId) {
        String sql = "SELECT id, name, display_name, type, state, content, version FROM wf_process_define WHERE id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, defineId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    ProcessInstance.ProcessDefine def = new ProcessInstance.ProcessDefine();
                    def.setId(rs.getLong("id"));
                    def.setName(rs.getString("name"));
                    def.setDisplayName(rs.getString("display_name"));
                    def.setType(rs.getString("type"));
                    def.setState(rs.getInt("state"));
                    def.setContent(rs.getBytes("content"));
                    def.setVersion(rs.getInt("version"));
                    return def;
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("查询流程定义失败", e);
        }
        return null;
    }

    // ── 流程定义写操作（v1.0.1）──

    @Override
    public void saveDefine(ProcessInstance.ProcessDefine define) {
        if (define.getId() == null) {
            define.setId(nextId());
        }
        String sql = "INSERT INTO wf_process_define (id, name, display_name, type, state, content, version, " +
                "create_time, create_user, update_time, update_user) VALUES (?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            LocalDateTime now = LocalDateTime.now();
            ps.setLong(1, define.getId());
            ps.setString(2, define.getName());
            ps.setString(3, define.getDisplayName());
            ps.setString(4, define.getType());
            ps.setInt(5, define.getState() != null ? define.getState() : 1);
            ps.setBytes(6, define.getContent());
            ps.setInt(7, define.getVersion() != null ? define.getVersion() : 1);
            ps.setTimestamp(8, toTimestamp(now));
            ps.setString(9, define.getUpdateUser());
            ps.setTimestamp(10, toTimestamp(now));
            ps.setString(11, define.getUpdateUser());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("保存流程定义失败", e);
        }
    }

    @Override
    public void updateDefine(ProcessInstance.ProcessDefine define) {
        String sql = "UPDATE wf_process_define SET name=?, display_name=?, type=?, state=?, content=?, " +
                "version=?, update_time=?, update_user=? WHERE id=?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, define.getName());
            ps.setString(2, define.getDisplayName());
            ps.setString(3, define.getType());
            ps.setInt(4, define.getState() != null ? define.getState() : 1);
            ps.setBytes(5, define.getContent());
            ps.setInt(6, define.getVersion() != null ? define.getVersion() : 1);
            ps.setTimestamp(7, toTimestamp(LocalDateTime.now()));
            ps.setString(8, define.getUpdateUser());
            ps.setLong(9, define.getId());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("更新流程定义失败", e);
        }
    }

    @Override
    public void updateDefineState(Long defineId, int state) {
        String sql = "UPDATE wf_process_define SET state=?, update_time=? WHERE id=?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, state);
            ps.setTimestamp(2, toTimestamp(LocalDateTime.now()));
            ps.setLong(3, defineId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("更新流程定义状态失败", e);
        }
    }

    @Override
    public void removeDefine(Long defineId) {
        String sql = "DELETE FROM wf_process_define WHERE id=?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, defineId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("删除流程定义失败", e);
        }
    }

    @Override
    public boolean hasInstancesByDefineId(Long defineId) {
        return queryCount("SELECT COUNT(1) FROM wf_process_instance WHERE process_define_id=?",
                java.util.Collections.singletonList(defineId)) > 0;
    }

    // ═══ 流程实例 ═══

    @Override
    public ProcessInstance findInstanceById(Long instanceId) {
        String sql = "SELECT id, parent_id, process_define_id, state, parent_node_name, " +
                "business_no, operator, expire_time, variable, " +
                "create_time, create_user, update_time, update_user " +
                "FROM wf_process_instance WHERE id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, instanceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    ProcessInstance inst = mapInstance(rs);
                    // 加载关联任务
                    inst.setTasks(findTasksByInstanceId(conn, instanceId));
                    return inst;
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("查询流程实例失败", e);
        }
        return null;
    }

    @Override
    public void saveInstance(ProcessInstance instance) {
        if (instance.getInstanceId() == null) {
            instance.setInstanceId(nextId());
        }
        String sql = "INSERT INTO wf_process_instance " +
                "(id, parent_id, process_define_id, state, parent_node_name, business_no, operator, " +
                "expire_time, variable, create_time, create_user, update_time, update_user) " +
                "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            setInstanceParams(ps, instance);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("保存流程实例失败", e);
        }
    }

    @Override
    public void updateInstance(ProcessInstance instance) {
        String sql = "UPDATE wf_process_instance SET state=?, parent_node_name=?, expire_time=?, " +
                "variable=?, update_time=?, update_user=? WHERE id=?";
        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, instance.getState() != null ? instance.getState() : 10);
                ps.setString(2, instance.getParentNodeName());
                ps.setTimestamp(3, toTimestamp(instance.getExpireTime()));
                ps.setString(4, toJson(instance.getVariables()));
                ps.setTimestamp(5, toTimestamp(LocalDateTime.now()));
                ps.setString(6, instance.getUpdateUser());
                ps.setLong(7, instance.getInstanceId());
                ps.executeUpdate();
            }
            // v1.0.1：级联持久化聚合内任务状态（撤回/挂起/激活等变更随同落库，同连接保证一致）
            if (instance.getTasks() != null) {
                for (ProcessTask task : instance.getTasks()) {
                    if (task.getTaskId() != null) {
                        updateTaskWithConn(conn, task);
                    }
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("更新流程实例失败", e);
        }
    }

    // ═══ 流程任务 ═══

    @Override
    public ProcessTask findTaskById(Long taskId) {
        String sql = "SELECT * FROM wf_process_task WHERE id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    ProcessTask task = mapTask(rs);
                    task.setActorIds(findTaskActors(conn, taskId));
                    return task;
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("查询流程任务失败", e);
        }
        return null;
    }

    @Override
    public void saveTask(ProcessTask task) {
        if (task.getTaskId() == null) {
            task.setTaskId(nextId());
        }
        String sql = "INSERT INTO wf_process_task " +
                "(id, process_instance_id, task_name, display_name, task_type, perform_type, task_state, " +
                "operator, finish_time, expire_time, form_key, task_parent_id, variable, " +
                "create_time, create_user, update_time, update_user) " +
                "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            setTaskParams(ps, task);
            ps.executeUpdate();
            // 同步参与人
            saveTaskActors(conn, task.getTaskId(), task.getActorIds(), task.getCreateUser());
        } catch (SQLException e) {
            throw new RuntimeException("保存流程任务失败", e);
        }
    }

    @Override
    public void updateTask(ProcessTask task) {
        try (Connection conn = dataSource.getConnection()) {
            updateTaskWithConn(conn, task);
        } catch (SQLException e) {
            throw new RuntimeException("更新流程任务失败", e);
        }
    }

    /** 同连接更新任务（供 updateInstance 级联复用，保证事务一致） */
    private void updateTaskWithConn(Connection conn, ProcessTask task) throws SQLException {
        String sql = "UPDATE wf_process_task SET task_state=?, operator=?, finish_time=?, expire_time=?, " +
                "variable=?, update_time=?, update_user=? WHERE id=?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, task.getTaskState() != null ? task.getTaskState() : 10);
            ps.setString(2, task.getActorId());
            ps.setTimestamp(3, toTimestamp(task.getFinishTime()));
            ps.setTimestamp(4, toTimestamp(task.getExpireTime()));
            ps.setString(5, toJson(task.getVariables()));
            ps.setTimestamp(6, toTimestamp(LocalDateTime.now()));
            ps.setString(7, task.getUpdateUser());
            ps.setLong(8, task.getTaskId());
            ps.executeUpdate();
            // 同步参与人
            saveTaskActors(conn, task.getTaskId(), task.getActorIds(), task.getUpdateUser());
        }
    }

    @Override
    public List<ProcessTask> findDoingTasks(Long instanceId, String[] taskNames) {
        StringBuilder sql = new StringBuilder("SELECT * FROM wf_process_task WHERE process_instance_id = ? AND task_state = 10");
        if (taskNames != null && taskNames.length > 0) {
            sql.append(" AND task_name IN (");
            for (int i = 0; i < taskNames.length; i++) sql.append(i == 0 ? "?" : ",?");
            sql.append(")");
        }
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setLong(1, instanceId);
            if (taskNames != null) {
                for (int i = 0; i < taskNames.length; i++) ps.setString(i + 2, taskNames[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return mapTasks(conn, rs);
            }
        } catch (SQLException e) {
            throw new RuntimeException("查询进行中任务失败", e);
        }
    }

    @Override
    public List<ProcessTask> findDoneTasks(Long instanceId, String[] taskNames) {
        StringBuilder sql = new StringBuilder("SELECT * FROM wf_process_task WHERE process_instance_id = ? AND task_state = 20");
        if (taskNames != null && taskNames.length > 0) {
            sql.append(" AND task_name IN (");
            for (int i = 0; i < taskNames.length; i++) sql.append(i == 0 ? "?" : ",?");
            sql.append(")");
        }
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setLong(1, instanceId);
            if (taskNames != null) {
                for (int i = 0; i < taskNames.length; i++) ps.setString(i + 2, taskNames[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return mapTasks(conn, rs);
            }
        } catch (SQLException e) {
            throw new RuntimeException("查询已完成任务失败", e);
        }
    }

    @Override
    public List<ProcessTask> findHistoryTasks(Long instanceId) {
        // issues/154①：排序键统一 id ASC（雪花 id 单调，同秒并发插入时比 create_time/update_time 确定）
        String sql = "SELECT * FROM wf_process_task WHERE process_instance_id = ? ORDER BY id ASC";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, instanceId);
            try (ResultSet rs = ps.executeQuery()) {
                return mapTasks(conn, rs);
            }
        } catch (SQLException e) {
            throw new RuntimeException("查询历史任务失败", e);
        }
    }

    // ═══ 抄送 ═══

    @Override
    public void createCcInstance(Long instanceId, String creator, String... actorIds) {
        String sql = "INSERT INTO wf_process_cc_instance " +
                "(id, process_instance_id, actor_id, state, create_time, create_user, update_time, update_user) " +
                "VALUES (?,?,?,0,?,?,?,?)";
        // issues/141 G2 写侧判重＝幂等空操作（spec 06 §4）：同一 (实例, 被抄送人) 已有 cc 行时
        // 直接跳过——不新增行、不重置未读（state 保持原值）、不更新原行时间（不碰 UPDATE，
        // create_time/update_time 逐字不变）。判重放在写侧而不是查询侧：查询保持现状不引入
        // DISTINCT（owner 2026-09-29 拍），历史重复行也不清理。
        // issues/142 B 批（spec 06 §2.11 尾注）：判据复用那一枚单点，不在这里留第二份 trim/判空副本。
        // 判重两侧都取 trim 后的值（硬要求②），库里万一还有未 trim 的历史行也不会与本次错开成两行。
        List<String> existing = StringUtils.normalizeActors(findCcActorIds(instanceId).toArray(new String[0]));
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            Timestamp now = new Timestamp(System.currentTimeMillis());
            for (String actorId : StringUtils.normalizeActors(actorIds)) {
                // issues/141 G10「空不创建行」（spec 06 §2.10）：空串/纯空白/null 一律丢弃、
                // 落库值取 trim 后的串——绕过引擎漏斗直连仓储的调用方也建不出 actor_id='' 的行，
                // 且 " 123 " 与 "123" 判为同一人（与上面的写侧判重同一条尺子）。
                if (existing.contains(actorId)) continue;
                ps.setLong(1, nextId());
                ps.setLong(2, instanceId);
                ps.setString(3, actorId);
                ps.setTimestamp(4, now);
                ps.setString(5, creator);
                ps.setTimestamp(6, now);
                ps.setString(7, creator);
                ps.executeUpdate();
                // 同一次调用内的重复也算"已存在"，只落一行
                existing.add(actorId);
            }
        } catch (SQLException e) {
            throw new RuntimeException("创建抄送失败", e);
        }
    }

    /**
     * issues/141 G2：某实例已有的 cc 行 actor id（写侧判重的读侧）。
     * 返回<b>可修改</b>的 List——{@link #createCcInstance} 要在插入过程中往里追加。
     */
    @Override
    public List<String> findCcActorIds(Long instanceId) {
        String sql = "SELECT actor_id FROM wf_process_cc_instance WHERE process_instance_id = ?";
        List<String> actorIds = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, instanceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) actorIds.add(rs.getString("actor_id"));
            }
        } catch (SQLException e) {
            throw new RuntimeException("查询抄送参与人失败", e);
        }
        return actorIds;
    }

    @Override
    public void updateCcStatus(Long instanceId, String actorId) {
        // issues/142 B 批（spec 06 §2.11 第 4 行）：比较取 trim 后的值（" 123 " 与 "123" 同一个人），
        // 空串/纯空白/null ⇒ 一行都不动。旧形状直接把入参塞进 WHERE，
        // 空 operator 会把 state=1 打到历史 actor_id='' 的脏行上（等于替脏数据洗白）。
        String normalized = StringUtils.normalizeActor(actorId);
        if (normalized == null) return;
        String sql = "UPDATE wf_process_cc_instance SET state=1, update_time=? WHERE process_instance_id=? AND actor_id=?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setTimestamp(1, new Timestamp(System.currentTimeMillis()));
            ps.setLong(2, instanceId);
            ps.setString(3, normalized);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("更新抄送状态失败", e);
        }
    }

    // ═══ 参与者 ═══

    @Override
    public List<String> findTaskActors(Long taskId) {
        try (Connection conn = dataSource.getConnection()) {
            return findTaskActors(conn, taskId);
        } catch (SQLException e) {
            throw new RuntimeException("查询任务参与者失败", e);
        }
    }

    @Override
    public void addTaskActor(Long taskId, List<String> actors) {
        // issues/142 B 批（spec 06 §2.11 第 5 行）：仓储写侧自己再挡一次——只修门面腿的话，
        // 绕过门面/引擎直连仓储的调用方照样能把空归属值灌进 actor_id。旧形状这里只挡 {@code a != null}
        // ＋判重，空串/纯空白全放行、值也不 trim。判据本体复用 StringUtils.normalizeActors（唯一单点）。
        List<String> normalized = StringUtils.normalizeActors(
                actors == null ? new String[0] : actors.toArray(new String[0]));
        if (normalized.isEmpty()) return;
        try (Connection conn = dataSource.getConnection()) {
            // 追加语义（对齐 boot2/boot3）：查已有参与者，去重后仅插入新增，不清空原参与者。
            // 比较两侧都取 trim 后的值（硬要求②），" 123 " 与 "123" 判为同一个人，与 §4 写侧判重咬合。
            List<String> existing = StringUtils.normalizeActors(findTaskActors(conn, taskId).toArray(new String[0]));
            List<String> toAdd = new ArrayList<>();
            for (String a : normalized) {
                if (!existing.contains(a)) {
                    toAdd.add(a);
                    existing.add(a);   // 同一次调用内的重复也只落一行
                }
            }
            insertTaskActors(conn, taskId, toAdd, null);
        } catch (SQLException e) {
            throw new RuntimeException("添加任务参与者失败", e);
        }
    }

    @Override
    public void removeTaskActor(Long taskId, List<String> actors) {
        // issues/137 §3-6（spec 06 §processTask/removeTaskActor 语义 6 · owner 2026-10-02 拍「两形并集」）：
        // 删除值先过 StringUtils.actorDeleteForms —— ① 空值一律不喂 DELETE（否则历史 actor_id='' 脏行被
        // 批量误删）；② 非空值同时以「原值」与「trim 值」两形进 IN：只取 trim 形 ⇒ 门面按语义 6 交出的
        // 脏行原值 " 9101 " 在真库 NO PAD 排序规则下删不掉而门面报成功（假成功）；只取原值 ⇒ 绕过门面
        // 直连仓储的调用方传 " 8601 " 删不掉写侧归一后的规范行（issues/142 §9.2）。
        // ③ 展开后为空 ⇒ 早退，一条 DELETE 都不发（不得退化成"清空该任务全部参与者"）。
        List<String> forms = StringUtils.actorDeleteForms(
                actors == null ? null : actors.toArray(new String[0]));
        if (forms.isEmpty()) return;
        StringBuilder sql = new StringBuilder("DELETE FROM wf_process_task_actor WHERE process_task_id = ? AND actor_id IN (");
        for (int i = 0; i < forms.size(); i++) sql.append(i == 0 ? "?" : ",?");
        sql.append(")");
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            ps.setLong(1, taskId);
            for (int i = 0; i < forms.size(); i++) ps.setString(i + 2, forms.get(i));
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("移除任务参与者失败", e);
        }
    }

    // ═══ 内部映射方法 ═══

    private ProcessInstance mapInstance(ResultSet rs) throws SQLException {
        ProcessInstance inst = new ProcessInstance();
        inst.setInstanceId(rs.getLong("id"));
        inst.setParentId(getLong(rs, "parent_id"));
        inst.setDefineId(rs.getLong("process_define_id"));
        inst.setState(rs.getInt("state"));
        inst.setParentNodeName(rs.getString("parent_node_name"));
        inst.setBusinessNo(rs.getString("business_no"));
        inst.setOperator(rs.getString("operator"));
        inst.setExpireTime(toLocalDateTime(rs.getTimestamp("expire_time")));
        inst.setVariables(fromJson(rs.getString("variable")));
        inst.setCreateTime(toLocalDateTime(rs.getTimestamp("create_time")));
        inst.setCreateUser(rs.getString("create_user"));
        inst.setUpdateTime(toLocalDateTime(rs.getTimestamp("update_time")));
        inst.setUpdateUser(rs.getString("update_user"));
        return inst;
    }

    private void setInstanceParams(PreparedStatement ps, ProcessInstance inst) throws SQLException {
        ps.setLong(1, inst.getInstanceId());
        setLong(ps, 2, inst.getParentId());
        ps.setLong(3, inst.getDefineId());
        ps.setInt(4, inst.getState() != null ? inst.getState() : 10);
        ps.setString(5, inst.getParentNodeName());
        ps.setString(6, inst.getBusinessNo());
        ps.setString(7, inst.getOperator());
        ps.setTimestamp(8, toTimestamp(inst.getExpireTime()));
        ps.setString(9, toJson(inst.getVariables()));
        ps.setTimestamp(10, toTimestamp(inst.getCreateTime() != null ? inst.getCreateTime() : LocalDateTime.now()));
        ps.setString(11, inst.getCreateUser());
        ps.setTimestamp(12, toTimestamp(inst.getUpdateTime() != null ? inst.getUpdateTime() : LocalDateTime.now()));
        ps.setString(13, inst.getUpdateUser());
    }

    private ProcessTask mapTask(ResultSet rs) throws SQLException {
        ProcessTask task = new ProcessTask();
        task.setTaskId(rs.getLong("id"));
        task.setProcessInstanceId(rs.getLong("process_instance_id"));
        task.setTaskName(rs.getString("task_name"));
        task.setDisplayName(rs.getString("display_name"));
        int taskType = rs.getInt("task_type");
        if (!rs.wasNull()) {
            for (ProcessTaskTypeEnum e : ProcessTaskTypeEnum.values()) {
                if (e.getCode() == taskType) { task.setTaskType(e); break; }
            }
        }
        int performType = rs.getInt("perform_type");
        if (!rs.wasNull()) {
            for (ProcessTaskPerformTypeEnum e : ProcessTaskPerformTypeEnum.values()) {
                if (e.getCode() == performType) { task.setPerformType(e); break; }
            }
        }
        task.setTaskState(rs.getInt("task_state"));
        task.setActorId(rs.getString("operator"));
        task.setFinishTime(toLocalDateTime(rs.getTimestamp("finish_time")));
        task.setExpireTime(toLocalDateTime(rs.getTimestamp("expire_time")));
        task.setFormKey(rs.getString("form_key"));
        task.setParentTaskId(getLong(rs, "task_parent_id"));
        task.setVariables(fromJson(rs.getString("variable")));
        task.setCreateTime(toLocalDateTime(rs.getTimestamp("create_time")));
        task.setCreateUser(rs.getString("create_user"));
        task.setUpdateTime(toLocalDateTime(rs.getTimestamp("update_time")));
        task.setUpdateUser(rs.getString("update_user"));
        return task;
    }

    private void setTaskParams(PreparedStatement ps, ProcessTask task) throws SQLException {
        ps.setLong(1, task.getTaskId());
        ps.setLong(2, task.getProcessInstanceId());
        ps.setString(3, task.getTaskName());
        ps.setString(4, task.getDisplayName());
        if (task.getTaskType() != null) ps.setInt(5, task.getTaskType().getCode()); else ps.setNull(5, Types.INTEGER);
        if (task.getPerformType() != null) ps.setInt(6, task.getPerformType().getCode()); else ps.setNull(6, Types.INTEGER);
        ps.setInt(7, task.getTaskState() != null ? task.getTaskState() : 10);
        ps.setString(8, task.getActorId());
        ps.setTimestamp(9, toTimestamp(task.getFinishTime()));
        ps.setTimestamp(10, toTimestamp(task.getExpireTime()));
        ps.setString(11, task.getFormKey());
        setLong(ps, 12, task.getParentTaskId());
        ps.setString(13, toJson(task.getVariables()));
        ps.setTimestamp(14, toTimestamp(task.getCreateTime() != null ? task.getCreateTime() : LocalDateTime.now()));
        ps.setString(15, task.getCreateUser());
        ps.setTimestamp(16, toTimestamp(task.getUpdateTime() != null ? task.getUpdateTime() : LocalDateTime.now()));
        ps.setString(17, task.getUpdateUser());
    }

    private List<ProcessTask> findTasksByInstanceId(Connection conn, Long instanceId) throws SQLException {
        String sql = "SELECT * FROM wf_process_task WHERE process_instance_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, instanceId);
            try (ResultSet rs = ps.executeQuery()) {
                return mapTasks(conn, rs);
            }
        }
    }

    private List<ProcessTask> mapTasks(Connection conn, ResultSet rs) throws SQLException {
        List<ProcessTask> tasks = new ArrayList<>();
        while (rs.next()) {
            ProcessTask task = mapTask(rs);
            task.setActorIds(findTaskActors(conn, task.getTaskId()));
            tasks.add(task);
        }
        return tasks;
    }

    private List<String> findTaskActors(Connection conn, Long taskId) throws SQLException {
        String sql = "SELECT actor_id FROM wf_process_task_actor WHERE process_task_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                List<String> actors = new ArrayList<>();
                while (rs.next()) actors.add(rs.getString("actor_id"));
                return actors;
            }
        }
    }

    private void saveTaskActors(Connection conn, Long taskId, List<String> actors, String createUser) throws SQLException {
        // 全量覆盖语义：saveTask/updateTask 同步"任务聚合副本"的参与者（权威副本全量落库）
        if (actors == null || actors.isEmpty()) return;
        // issues/262：不在二级索引 idx_process_task_actor_ptid 上无条件 DELETE（MySQL RR 下
        // 零匹配也留 gap 锁，雪花号让并发新建的 task_id 全落同一最右 gap，与 INSERT 的
        // insert intention 互等成 1213 死锁）。先一致性读主键：无行就不发 DELETE，有行按主键
        // id IN (...) 删（唯一索引等值不留 gap）；SELECT 不加锁。
        List<Long> existingIds = new ArrayList<>();
        try (PreparedStatement sps = conn.prepareStatement(
                "SELECT id FROM wf_process_task_actor WHERE process_task_id = ?")) {
            sps.setLong(1, taskId);
            try (ResultSet rs = sps.executeQuery()) {
                while (rs.next()) existingIds.add(rs.getLong(1));
            }
        }
        if (!existingIds.isEmpty()) {
            StringBuilder in = new StringBuilder();
            for (int i = 0; i < existingIds.size(); i++) {
                if (i > 0) in.append(',');
                in.append('?');
            }
            try (PreparedStatement dps = conn.prepareStatement(
                    "DELETE FROM wf_process_task_actor WHERE id IN (" + in + ")")) {
                for (int i = 0; i < existingIds.size(); i++) {
                    dps.setLong(i + 1, existingIds.get(i));
                }
                dps.executeUpdate();
            }
        }
        insertTaskActors(conn, taskId, actors, createUser);
    }

    /** 纯插入参与者（addTaskActor 追加语义用，不删除已有） */
    private void insertTaskActors(Connection conn, Long taskId, List<String> actors, String createUser) throws SQLException {
        // issues/142 B 批（spec 06 §2.11 第 5 行）：真正的插入腿自己再挡一次（trim＋丢空＋同批折叠）。
        // addTaskActor 与 saveTaskActors（聚合副本/委托并入的全量覆写腿）都汇到这一支，
        // 只挡 addTaskActor 就等于留一个后门；旧形状在这里无任何值判据，
        // null 元素撞 actor_id NOT NULL 约束 ⇒ 一人生病、整批停药。
        List<String> normalized = StringUtils.normalizeActors(
                actors == null ? new String[0] : actors.toArray(new String[0]));
        if (normalized.isEmpty()) return;
        String insertSql = "INSERT INTO wf_process_task_actor (id, process_task_id, actor_id, create_time, create_user) VALUES (?,?,?,?,?)";
        try (PreparedStatement ips = conn.prepareStatement(insertSql)) {
            Timestamp now = new Timestamp(System.currentTimeMillis());
            for (String actorId : normalized) {
                ips.setLong(1, nextId());
                ips.setLong(2, taskId);
                ips.setString(3, actorId);
                ips.setTimestamp(4, now);
                ips.setString(5, createUser);
                ips.executeUpdate();
            }
        }
    }

    // ═══ JSON 工具 ═══

    private String toJson(FlowData data) {
        if (data == null || data.isEmpty()) return null;
        IJsonProvider json = ServiceContext.find(IJsonProvider.class);
        if (json != null) return json.toJson(data);
        return data.toString();
    }

    private FlowData fromJson(String jsonStr) {
        if (jsonStr == null || jsonStr.isEmpty()) return FlowData.create();
        IJsonProvider jsonProvider = ServiceContext.find(IJsonProvider.class);
        if (jsonProvider != null) {
            @SuppressWarnings("unchecked")
            FlowData data = jsonProvider.fromJson(jsonStr, FlowData.class);
            return data != null ? data : FlowData.create();
        }
        return FlowData.create();
    }

    // ═══ 时间转换 ═══

    private static Timestamp toTimestamp(LocalDateTime ldt) {
        if (ldt == null) return null;
        return Timestamp.valueOf(ldt);
    }

    private static LocalDateTime toLocalDateTime(Timestamp ts) {
        if (ts == null) return null;
        return ts.toLocalDateTime();
    }

    private static Long getLong(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    private static void setLong(PreparedStatement ps, int idx, Long val) throws SQLException {
        if (val == null) ps.setNull(idx, Types.BIGINT);
        else ps.setLong(idx, val);
    }

    // ═══════════════════════════════════════
    // 前端分页查询
    // ═══════════════════════════════════════

    @Override
    public PageResult<TaskRow> pageTodoTasks(PageQuery query) {
        return pageTasks(query, false, TASK_TODO_WHITELIST);
    }

    @Override
    public PageResult<TaskRow> pageDoneTasks(PageQuery query) {
        return pageTasks(query, true, TASK_DONE_WHITELIST);
    }

    @Override
    public PageResult<InstanceRow> pageInstances(PageQuery query) {
        return pageInstances(query, false, INSTANCE_WHITELIST);
    }

    @Override
    public PageResult<InstanceRow> pageCcInstances(PageQuery query) {
        // issues/141 G1 归属条件必填（spec 06 §2.5「抄送分页同一条尺子」）：cc.actor_id 缺失或为空值
        // ⇒ 空页。旧形状是 LEFT JOIN 不带条件返回**全部实例**（php PDO 那面反面教材），而本栈内存仓
        // 只放"有 cc 行的实例"——同一栈两个仓储两个答案正是 issues/117 场景 27 立过法的那一类，
        // 所以 SQL 仓与内存仓必须钉在同一条判据上。空值档另由 OWNERSHIP_COLUMNS（issues/129）兜，
        // 这一格补的是"条件整条没给"。
        if (!hasEffectiveCondition(query, "cc.actor_id")) {
            return PageResult.of(query.getPageNum(), query.getPageSize(), 0, new ArrayList<InstanceRow>());
        }
        return pageInstances(query, true, CC_INSTANCE_WHITELIST);
    }

    /**
     * 是否给了某一列的<b>有效</b>条件（值非 null、字符串非全空白、集合非空）。
     * issues/141 G1：归属谓词"必填"的判据；空串/全空白/null 都算没填，与
     * {@link #buildWhere} 的 OWNERSHIP_COLUMNS 空值档同一口径。
     */
    private static boolean hasEffectiveCondition(PageQuery query, String column) {
        if (query == null) return false;
        for (PageQuery.Condition cond : query.getConditions()) {
            if (!column.equals(cond.getColumn())) continue;
            Object val = cond.getValue();
            if (val == null) continue;
            if (val instanceof String && ((String) val).trim().isEmpty()) continue;
            if (val instanceof java.util.Collection && ((java.util.Collection<?>) val).isEmpty()) continue;
            return true;
        }
        return false;
    }

    @Override
    public PageResult<DefineRow> pageDefines(PageQuery query) {
        StringBuilder baseSql = new StringBuilder("FROM wf_process_define t WHERE 1=1");
        List<Object> params = new ArrayList<>();
        buildWhere(baseSql, params, query, DEFINE_WHITELIST);

        String countSql = "SELECT COUNT(*) " + baseSql;
        int total = queryCount(countSql, params);

        buildOrder(baseSql, query, "t.", DEFINE_WHITELIST);
        baseSql.append(" LIMIT ? OFFSET ?");
        params.add(query.getPageSize());
        params.add((query.getPageNum() - 1) * query.getPageSize());

        String dataSql = "SELECT t.* " + baseSql;
        List<DefineRow> rows = queryList(dataSql, params, rs -> {
            DefineRow r = new DefineRow();
            r.setId(rs.getLong("id"));
            r.setName(rs.getString("name"));
            r.setDisplayName(rs.getString("display_name"));
            r.setType(rs.getString("type"));
            r.setState(rs.getInt("state"));
            r.setVersion(rs.getInt("version"));
            r.setCreateTime(toLocalDateTime(rs.getTimestamp("create_time")));
            r.setCreateUser(rs.getString("create_user"));
            r.setUpdateTime(toLocalDateTime(rs.getTimestamp("update_time")));
            r.setUpdateUser(rs.getString("update_user"));
            return r;
        });
        return PageResult.of(query.getPageNum(), query.getPageSize(), total, rows);
    }

    @Override
    public int countTodoTasks(Long userId) {
        String sql = "SELECT COUNT(*) FROM wf_process_task t " +
                "LEFT JOIN wf_process_task_actor pta ON t.id = pta.process_task_id " +
                "WHERE t.task_state = 10 AND pta.actor_id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, String.valueOf(userId));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            return 0;
        }
    }

    // ═══════════════════════════════════════
    // 统计查询方法（issues/103）
    // ═══════════════════════════════════════

    private static final java.util.Set<String> INSTANCE_TIME_FIELD_WHITELIST =
            new java.util.HashSet<>(java.util.Arrays.asList("create_time"));

    @Override
    public List<InstanceStatsRow> queryInstancesForStats(List<Integer> stateIn, String timeField, LocalDateTime start, LocalDateTime end) {
        StringBuilder sql = new StringBuilder("SELECT id, state, create_time, process_define_id, operator FROM wf_process_instance WHERE 1=1");
        List<Object> params = new ArrayList<>();

        if (stateIn != null && !stateIn.isEmpty()) {
            sql.append(" AND state IN (");
            for (int i = 0; i < stateIn.size(); i++) sql.append(i == 0 ? "?" : ",?");
            sql.append(")");
            for (Integer s : stateIn) params.add(s);
        }

        String tf = (timeField != null && INSTANCE_TIME_FIELD_WHITELIST.contains(timeField)) ? timeField : "create_time";
        if (start != null) {
            sql.append(" AND ").append(tf).append(" >= ?");
            params.add(toTimestamp(start));
        }
        if (end != null) {
            sql.append(" AND ").append(tf).append(" < ?");
            params.add(toTimestamp(end.plusSeconds(1)));
        }

        return queryList(sql.toString(), params, rs -> {
            InstanceStatsRow r = new InstanceStatsRow();
            r.setId(rs.getLong("id"));
            r.setState(rs.getInt("state"));
            r.setCreateTime(toLocalDateTime(rs.getTimestamp("create_time")));
            r.setProcessDefineId(rs.getLong("process_define_id"));
            r.setOperator(rs.getString("operator"));
            return r;
        });
    }

    @Override
    public List<TaskStatsRow> queryTasksForStats(Integer state, LocalDateTime start, LocalDateTime end) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, process_instance_id, task_state, perform_type, operator, display_name, " +
                "create_time, finish_time, expire_time FROM wf_process_task WHERE 1=1");
        List<Object> params = new ArrayList<>();

        if (state != null) {
            sql.append(" AND task_state = ?");
            params.add(state);
        }

        String timeCol = (state != null && state == 20) ? "finish_time" : "create_time";
        if (start != null) {
            sql.append(" AND ").append(timeCol).append(" >= ?");
            params.add(toTimestamp(start));
        }
        if (end != null) {
            sql.append(" AND ").append(timeCol).append(" < ?");
            params.add(toTimestamp(end.plusSeconds(1)));
        }

        return queryList(sql.toString(), params, rs -> {
            TaskStatsRow r = new TaskStatsRow();
            r.setId(rs.getLong("id"));
            r.setProcessInstanceId(rs.getLong("process_instance_id"));
            r.setTaskState(rs.getInt("task_state"));
            r.setPerformType(rs.getInt("perform_type"));
            r.setOperator(rs.getString("operator"));
            r.setDisplayName(rs.getString("display_name"));
            r.setCreateTime(toLocalDateTime(rs.getTimestamp("create_time")));
            r.setFinishTime(toLocalDateTime(rs.getTimestamp("finish_time")));
            r.setExpireTime(toLocalDateTime(rs.getTimestamp("expire_time")));
            return r;
        });
    }

    @Override
    public int statsAvgCompletedDurationSeconds(LocalDateTime start, LocalDateTime end) {
        StringBuilder sql = new StringBuilder(
                "SELECT ROUND(AVG(dur)) FROM (" +
                " SELECT TIMESTAMPDIFF(SECOND, i.create_time, MAX(t.finish_time)) AS dur" +
                " FROM wf_process_instance i" +
                " JOIN wf_process_task t ON t.process_instance_id = i.id" +
                " WHERE i.state = 20");
        List<Object> params = new ArrayList<>();
        if (start != null) {
            sql.append(" AND i.create_time >= ?");
            params.add(toTimestamp(start));
        }
        if (end != null) {
            sql.append(" AND i.create_time < DATE_ADD(?, INTERVAL 1 SECOND)");
            params.add(toTimestamp(end));
        }
        sql.append(" GROUP BY i.id) x WHERE dur IS NOT NULL");

        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    int v = rs.getInt(1);
                    return rs.wasNull() ? 0 : v;
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("统计平均完成时长失败", e);
        }
        return 0;
    }

    /**
     * 统计类判据的统一"现在"（issues/125）。
     *
     * <p>默认取 JVM 本地钟，与本仓储写进 {@code create_time}/{@code expire_time}/{@code update_time}
     * 的是同一把尺子。<b>不要改成 SQL 里的 {@code NOW()}</b>：那取的是数据库会话时区
     * （{@code @@session.time_zone}），与引擎写入的时间列不同基准，宿主时区 ≠ 库时区时
     * 整批统计会平移一个时区差（160 实测差 8 小时）。单测/子类可覆写本方法注入偏移钟来验判据有牙。</p>
     */
    protected LocalDateTime statsNow() {
        return LocalDateTime.now();
    }

    @Override
    public int[] statsPendingAndOverdueCount() {
        // issues/125：now 由引擎侧供给并作为绑定参数进 SQL；本方法内只取一次，两半用同一个值
        LocalDateTime now = statsNow();
        String sql = "SELECT COUNT(*) AS pending, " +
                "SUM(CASE WHEN expire_time IS NOT NULL AND expire_time < ? THEN 1 ELSE 0 END) AS overdue " +
                "FROM wf_process_task WHERE task_state = 10";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setTimestamp(1, toTimestamp(now));
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    int pending = rs.getInt("pending");
                    int overdue = rs.getInt("overdue");
                    if (rs.wasNull()) overdue = 0;
                    return new int[]{pending, overdue};
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("统计待办/逾期数失败", e);
        }
        return new int[]{0, 0};
    }

    @Override
    public int[] statsCompletedTaskAggregate() {
        String sql = "SELECT COUNT(*) AS total, " +
                "SUM(CASE WHEN perform_type = 1 THEN 1 ELSE 0 END) AS countersign, " +
                "SUM(CASE WHEN expire_time IS NOT NULL AND finish_time <= expire_time THEN 1 ELSE 0 END) AS ontime, " +
                "SUM(CASE WHEN expire_time IS NOT NULL THEN 1 ELSE 0 END) AS ontimedenom " +
                "FROM wf_process_task WHERE task_state = 20";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                int total = rs.getInt("total");
                int countersign = rs.getInt("countersign");
                if (rs.wasNull()) countersign = 0;
                int ontime = rs.getInt("ontime");
                if (rs.wasNull()) ontime = 0;
                int ontimedenom = rs.getInt("ontimedenom");
                if (rs.wasNull()) ontimedenom = 0;
                return new int[]{total, countersign, ontime, ontimedenom};
            }
        } catch (SQLException e) {
            throw new RuntimeException("统计已完成任务聚合失败", e);
        }
        return new int[]{0, 0, 0, 0};
    }

    @Override
    public List<Map<String, Object>> statsStuckNodeGroup(int limit) {
        String sql = "SELECT display_name AS `key`, COUNT(*) AS `count` " +
                "FROM wf_process_task WHERE task_state = 10 " +
                "GROUP BY display_name ORDER BY `count` DESC LIMIT ?";
        List<Map<String, Object>> result = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("key", rs.getString("key"));
                    m.put("count", rs.getInt("count"));
                    result.add(m);
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("统计积压节点失败", e);
        }
        return result;
    }

    @Override
    public List<Map<String, Object>> statsStuckApproverGroup(int limit) {
        String sql = "SELECT a.actor_id AS `key`, COUNT(*) AS `count` " +
                "FROM wf_process_task_actor a " +
                "JOIN wf_process_task t ON t.id = a.process_task_id " +
                "WHERE t.task_state = 10 " +
                "GROUP BY a.actor_id ORDER BY `count` DESC LIMIT ?";
        List<Map<String, Object>> result = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("key", rs.getString("key"));
                    m.put("count", rs.getInt("count"));
                    result.add(m);
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("统计积压审批人失败", e);
        }
        return result;
    }

    @Override
    public List<Map<String, Object>> statsDefineGroup(LocalDateTime start, LocalDateTime end, int limit) {
        // D：对齐内置线 mapper——count 全实例不过滤 state、avg 仅对 state=20 实例聚合、
        // inner join define、子查询取每实例 MAX(finish_time)
        StringBuilder sql = new StringBuilder(
                "SELECT pd.name AS `key`, pd.display_name AS label, COUNT(*) AS `count`, " +
                "ROUND(AVG(CASE WHEN i.state = 20 AND sub.maxft IS NOT NULL " +
                "THEN TIMESTAMPDIFF(SECOND, i.create_time, sub.maxft) END)) AS avgDurationSeconds " +
                "FROM wf_process_instance i " +
                "JOIN wf_process_define pd ON i.process_define_id = pd.id " +
                "LEFT JOIN (SELECT process_instance_id, MAX(finish_time) AS maxft " +
                "FROM wf_process_task GROUP BY process_instance_id) sub ON sub.process_instance_id = i.id");
        List<Object> params = new ArrayList<>();
        if (start != null) {
            sql.append(" WHERE i.create_time >= ?");
            params.add(toTimestamp(start));
        }
        if (end != null) {
            sql.append((start != null ? " AND " : " WHERE ") + "i.create_time < DATE_ADD(?, INTERVAL 1 SECOND)");
            params.add(toTimestamp(end));
        }
        sql.append(" GROUP BY pd.id, pd.name, pd.display_name ORDER BY `count` DESC LIMIT ?");
        params.add(limit);

        List<Map<String, Object>> result = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("key", rs.getString("key"));
                    m.put("label", rs.getString("label"));
                    m.put("count", rs.getInt("count"));
                    long avg = rs.getLong("avgDurationSeconds");
                    // issues/105：avg 出参 int（Long 会被集成层 id 字符串化规则误伤）
                    m.put("avgDurationSeconds", rs.wasNull() ? null : (int) avg);
                    result.add(m);
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("按流程定义分组统计失败", e);
        }
        return result;
    }

    @Override
    public List<Integer> statsCompletedInstanceDurations(LocalDateTime start, LocalDateTime end) {
        StringBuilder sql = new StringBuilder(
                "SELECT TIMESTAMPDIFF(SECOND, i.create_time, " +
                "(SELECT MAX(t2.finish_time) FROM wf_process_task t2 WHERE t2.process_instance_id = i.id)) AS dur " +
                "FROM wf_process_instance i " +
                "WHERE i.state = 20");
        List<Object> params = new ArrayList<>();
        if (start != null) {
            sql.append(" AND i.create_time >= ?");
            params.add(toTimestamp(start));
        }
        if (end != null) {
            sql.append(" AND i.create_time < DATE_ADD(?, INTERVAL 1 SECOND)");
            params.add(toTimestamp(end));
        }

        List<Integer> durations = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long dur = rs.getLong("dur");
                    if (!rs.wasNull()) {
                        durations.add((int) dur);
                    }
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("已完成实例耗时查询失败", e);
        }
        return durations;
    }

    private PageResult<TaskRow> pageTasks(PageQuery query, boolean done, java.util.Set<String> whitelist) {
        StringBuilder baseSql = new StringBuilder(
                "FROM wf_process_task t " +
                "LEFT JOIN wf_process_instance pi ON t.process_instance_id = pi.id " +
                "LEFT JOIN wf_process_define pd ON pi.process_define_id = pd.id " +
                "LEFT JOIN wf_process_task_actor pta ON t.id = pta.process_task_id " +
                "WHERE 1=1");
        List<Object> params = new ArrayList<>();

        // 待办/已办过滤
        if (done) {
            baseSql.append(" AND t.task_state <> 10");
        } else {
            baseSql.append(" AND t.task_state = 10");
        }

        buildWhere(baseSql, params, query, whitelist);

        String countSql = "SELECT COUNT(DISTINCT t.id) " + baseSql;
        int total = queryCount(countSql, params);

        buildOrder(baseSql, query, "t.", whitelist);
        baseSql.append(" LIMIT ? OFFSET ?");
        params.add(query.getPageSize());
        params.add((query.getPageNum() - 1) * query.getPageSize());

        String dataSql = "SELECT DISTINCT t.*, pd.name AS process_define_name, pd.display_name AS process_define_display_name, " +
                "pd.version AS process_define_version, pi.variable AS instance_variable, pi.create_time AS instance_create_time, " +
                "pi.state AS instance_state " + baseSql;
        List<TaskRow> rows = queryList(dataSql, params, this::mapTaskRow);
        return PageResult.of(query.getPageNum(), query.getPageSize(), total, rows);
    }

    private PageResult<InstanceRow> pageInstances(PageQuery query, boolean cc, java.util.Set<String> whitelist) {
        StringBuilder baseSql = new StringBuilder(
                "FROM wf_process_instance t " +
                "LEFT JOIN wf_process_define pd ON t.process_define_id = pd.id ");
        if (cc) baseSql.append("LEFT JOIN wf_process_cc_instance cc ON t.id = cc.process_instance_id ");
        baseSql.append("WHERE 1=1");

        List<Object> params = new ArrayList<>();
        buildWhere(baseSql, params, query, whitelist);

        String countSql = "SELECT COUNT(*) " + baseSql;
        int total = queryCount(countSql, params);

        buildOrder(baseSql, query, "t.", whitelist);
        baseSql.append(" LIMIT ? OFFSET ?");
        params.add(query.getPageSize());
        params.add((query.getPageNum() - 1) * query.getPageSize());

        String dataSql = "SELECT pd.name AS pd_name, pd.display_name AS pd_display_name, pd.version AS pd_version, t.* " + baseSql;
        List<InstanceRow> rows = queryList(dataSql, params, rs -> {
            InstanceRow r = new InstanceRow();
            r.setId(rs.getLong("id"));
            r.setParentId(getLong(rs, "parent_id"));
            r.setProcessDefineId(rs.getLong("process_define_id"));
            r.setState(rs.getInt("state"));
            r.setParentNodeName(rs.getString("parent_node_name"));
            r.setBusinessNo(rs.getString("business_no"));
            r.setOperator(rs.getString("operator"));
            r.setExpireTime(toLocalDateTime(rs.getTimestamp("expire_time")));
            r.setVariable(rs.getString("variable"));
            r.setCreateTime(toLocalDateTime(rs.getTimestamp("create_time")));
            r.setCreateUser(rs.getString("create_user"));
            r.setUpdateTime(toLocalDateTime(rs.getTimestamp("update_time")));
            r.setUpdateUser(rs.getString("update_user"));
            r.setProcessDefineName(rs.getString("pd_name"));
            r.setProcessDefineDisplayName(rs.getString("pd_display_name"));
            r.setProcessDefineVersion(rs.getInt("pd_version"));
            return r;
        });
        return PageResult.of(query.getPageNum(), query.getPageSize(), total, rows);
    }

    private TaskRow mapTaskRow(ResultSet rs) throws SQLException {
        TaskRow r = new TaskRow();
        r.setId(rs.getLong("id"));
        r.setProcessInstanceId(rs.getLong("process_instance_id"));
        r.setTaskName(rs.getString("task_name"));
        r.setDisplayName(rs.getString("display_name"));
        r.setTaskType(rs.getInt("task_type"));
        r.setPerformType(rs.getInt("perform_type"));
        r.setTaskState(rs.getInt("task_state"));
        r.setOperator(rs.getString("operator"));
        r.setFinishTime(toLocalDateTime(rs.getTimestamp("finish_time")));
        r.setExpireTime(toLocalDateTime(rs.getTimestamp("expire_time")));
        r.setFormKey(rs.getString("form_key"));
        r.setTaskParentId(getLong(rs, "task_parent_id"));
        r.setVariable(rs.getString("variable"));
        r.setCreateTime(toLocalDateTime(rs.getTimestamp("create_time")));
        r.setCreateUser(rs.getString("create_user"));
        r.setUpdateTime(toLocalDateTime(rs.getTimestamp("update_time")));
        r.setUpdateUser(rs.getString("update_user"));
        r.setProcessDefineName(rs.getString("process_define_name"));
        r.setProcessDefineDisplayName(rs.getString("process_define_display_name"));
        r.setInstanceVariable(rs.getString("instance_variable"));
        r.setInstanceCreateTime(toLocalDateTime(rs.getTimestamp("instance_create_time")));
        r.setInstanceState(rs.getInt("instance_state"));
        return r;
    }

    // ═══ 通用 WHERE 构建（白名单 + 参数化） ═══

    private void buildWhere(StringBuilder sql, List<Object> params, PageQuery query, java.util.Set<String> whitelist) {
        for (PageQuery.Condition cond : query.getConditions()) {
            String col = cond.getColumn();
            if (!whitelist.contains(col)) continue; // 不在白名单，丢弃
            Object val = cond.getValue();
            // issues/129 案 A 第二层：归属谓词列拿到空值 ⇒ 空页，而不是"这条条件不加"。
            // 门面已把空串归一化成缺省（JeeflowFacade.operatorArg），这一道防的是绕过门面直接
            // 调仓储的调用方与将来的门面改动——只留门面那半不算修完（rust 1.0.17 同为两层）。
            // 只收归属列：下面那句"空值当作没填"是 PageQuery 对 m_LIKE_* 等可选过滤的通用放行，
            // 照字面改成"空值即空页"会把可选过滤一起改坏。
            boolean blankVal = val == null || (val instanceof String && ((String) val).trim().isEmpty());
            if (blankVal && "EQ".equalsIgnoreCase(cond.getOperator())
                    && OWNERSHIP_COLUMNS.contains(cond.getColumn())) {
                sql.append(" AND 1=0");
                continue;
            }
            if (val == null || (val instanceof String && ((String) val).isEmpty())) continue;

            switch (cond.getOperator().toUpperCase()) {
                case "EQ":
                    sql.append(" AND ").append(col).append(" = ?");
                    params.add(val);
                    break;
                case "NE":
                    sql.append(" AND ").append(col).append(" <> ?");
                    params.add(val);
                    break;
                case "LIKE":
                case "LLIKE":
                case "RLIKE":
                    sql.append(" AND ").append(col).append(" LIKE ?");
                    String v = val.toString();
                    if ("LIKE".equalsIgnoreCase(cond.getOperator())) v = "%" + v + "%";
                    else if ("LLIKE".equalsIgnoreCase(cond.getOperator())) v = "%" + v;
                    else v = v + "%";
                    params.add(v);
                    break;
                case "GT":
                    sql.append(" AND ").append(col).append(" > ?");
                    params.add(val);
                    break;
                case "GE":
                    sql.append(" AND ").append(col).append(" >= ?");
                    params.add(val);
                    break;
                case "LT":
                    sql.append(" AND ").append(col).append(" < ?");
                    params.add(val);
                    break;
                case "LE":
                    sql.append(" AND ").append(col).append(" <= ?");
                    params.add(val);
                    break;
                case "IN":
                case "NIN":
                    if (val instanceof List) {
                        List<?> list = (List<?>) val;
                        if (list.isEmpty()) continue;
                        sql.append(" AND ").append(col).append("IN".equalsIgnoreCase(cond.getOperator()) ? " IN (" : " NOT IN (");
                        for (int i = 0; i < list.size(); i++) {
                            sql.append(i == 0 ? "?" : ",?");
                            params.add(list.get(i));
                        }
                        sql.append(")");
                    }
                    break;
                case "BT":
                    if (val instanceof List && ((List<?>) val).size() == 2) {
                        List<?> list = (List<?>) val;
                        sql.append(" AND ").append(col).append(" BETWEEN ? AND ?");
                        params.add(list.get(0));
                        params.add(list.get(1));
                    }
                    break;
            }
        }
    }

    private void buildOrder(StringBuilder sql, PageQuery query, String defaultAlias, java.util.Set<String> whitelist) {
        String orderBy = query.getOrderBy();
        if (orderBy == null || orderBy.isEmpty()) {
            sql.append(" ORDER BY ").append(defaultAlias).append("id DESC");
            return;
        }
        StringBuilder order = new StringBuilder();
        for (String part : orderBy.split(",")) {
            String[] kv = part.trim().split("\\s+");
            String col = kv[0];
            String dir = kv.length > 1 ? kv[1].toUpperCase() : "ASC";
            if (!whitelist.contains(col) && !whitelist.contains(defaultAlias + col)) {
                col = defaultAlias + col;
                if (!whitelist.contains(col)) continue;
            }
            if (order.length() > 0) order.append(", ");
            order.append(col).append(" ").append(dir);
        }
        if (order.length() > 0) {
            sql.append(" ORDER BY ").append(order);
        } else {
            sql.append(" ORDER BY ").append(defaultAlias).append("id DESC");
        }
    }

    private int queryCount(String sql, List<Object> params) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            throw new RuntimeException("count 查询失败", e);
        }
    }

    @FunctionalInterface
    private interface RowMapper<T> { T map(ResultSet rs) throws SQLException; }

    private <T> List<T> queryList(String sql, List<Object> params, RowMapper<T> mapper) {
        List<T> result = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.add(mapper.map(rs));
            }
        } catch (SQLException e) {
            throw new RuntimeException("查询失败", e);
        }
        return result;
    }

    // ═══ 列白名单（与 mldong-boot2 别名一致） ═══

    /**
     * 归属谓词列（issues/129）：这几列定义"这条记录属于谁"，空值绝不能等于"不过滤"。
     * 取自门面实际 add 的那四个条件（todoList 用 pta.actor_id、doneList/instancePage 用 t.operator、
     * ccList 用 cc.actor_id、任务分页里带出的实例发起人用 pi.operator）。
     */
    private static final java.util.Set<String> OWNERSHIP_COLUMNS = new java.util.HashSet<>(
            java.util.Arrays.asList("t.operator", "pi.operator", "pta.actor_id", "cc.actor_id"));

    private static final java.util.Set<String> TASK_TODO_WHITELIST = new java.util.HashSet<>(java.util.Arrays.asList(
            "t.id", "t.task_name", "t.display_name", "t.task_type", "t.perform_type", "t.task_state",
            "t.operator", "t.form_key", "t.create_time", "t.finish_time", "t.expire_time",
            "t.process_instance_id", "t.task_parent_id", "t.variable",
            "pi.id", "pi.business_no", "pi.operator", "pi.create_time", "pi.state",
            "pd.name", "pd.display_name", "pd.type",
            "pta.actor_id", "pta.process_task_id"
    ));

    private static final java.util.Set<String> TASK_DONE_WHITELIST = TASK_TODO_WHITELIST;

    private static final java.util.Set<String> INSTANCE_WHITELIST = new java.util.HashSet<>(java.util.Arrays.asList(
            "t.id", "t.parent_id", "t.process_define_id", "t.state", "t.business_no",
            "t.operator", "t.create_time", "t.expire_time", "t.variable",
            "pd.name", "pd.display_name", "pd.type", "pd.version"
    ));

    private static final java.util.Set<String> CC_INSTANCE_WHITELIST = new java.util.HashSet<>(java.util.Arrays.asList(
            "t.id", "t.process_define_id", "t.state", "t.business_no", "t.operator",
            "t.create_time", "t.variable",
            "pd.name", "pd.display_name", "pd.type", "pd.version",
            "cc.actor_id", "cc.state"
    ));

    private static final java.util.Set<String> DEFINE_WHITELIST = new java.util.HashSet<>(java.util.Arrays.asList(
            "t.id", "t.name", "t.display_name", "t.type", "t.state", "t.version",
            "t.create_time", "t.update_time"
    ));

    private static long lastMillis = 0;
    private static int seq = 0;

    private static synchronized long nextId() {
        IIdGenerator gen = ServiceContext.find(IIdGenerator.class);
        if (gen != null) return gen.nextId();
        long ts = System.currentTimeMillis();
        if (ts == lastMillis) {
            seq++;
        } else {
            seq = 0;
            lastMillis = ts;
        }
        return (ts << 10) | (seq & 0x3FF);
    }
}
