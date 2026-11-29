package com.mldong.jeeflow.test;

import com.mldong.jeeflow.Configuration;
import com.mldong.jeeflow.core.JeeflowEngine;
import com.mldong.jeeflow.core.JeeflowEngineImpl;
import com.mldong.jeeflow.core.ServiceContext;
import com.mldong.jeeflow.domain.FlowData;
import com.mldong.jeeflow.domain.ProcessInstance;
import com.mldong.jeeflow.domain.ProcessTask;
import com.mldong.jeeflow.facade.JeeflowFacade;
import com.mldong.jeeflow.spi.IOrgUserProvider;
import com.mldong.jeeflow.spi.IUserProvider;
import com.mldong.jeeflow.spi.IUserSearchProvider;
import com.mldong.jeeflow.spi.PageQuery;
import com.mldong.jeeflow.spi.PageResult;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class CandidatePageFallbackTest {

    private JeeflowEngine engine;
    private MemoryProcessRepository repo;
    private JeeflowFacade facade;

    @Before
    public void setUp() {
        Configuration config = new Configuration();
        repo = new MemoryProcessRepository();
        ServiceContext.put("repository", repo);
        ServiceContext.put("json", new TestJsonProvider());
        ServiceContext.put("expr", new TestExpressionEvaluator());
        ServiceContext.put("user", new IUserProvider() {
            @Override
            public IUserProvider.UserInfo getUser(String userId) {
                IUserProvider.UserInfo user = new IUserProvider.UserInfo();
                user.setUserId(userId);
                user.setRealName("用户" + userId);
                return user;
            }
        });
        ServiceContext.put("org", new IOrgUserProvider() {
            @Override
            public List<String> findDeptLeaders(String deptId) { return null; }
            @Override
            public List<String> findDeptMainLeaders(String deptId) { return null; }
            @Override
            public List<String> findByRole(String roleCode) { return null; }
        });
        engine = new JeeflowEngineImpl();
        assertNotNull(ServiceContext.getContext());
        assertSame(repo, ServiceContext.find(com.mldong.jeeflow.spi.IProcessRepository.class));
        engine.configure(config);
        facade = new JeeflowFacade(engine, repo, new MemoryProcessExtRepository());
    }

    private ProcessInstance.ProcessDefine registerContent(String name, String content) {
        ProcessInstance.ProcessDefine def = new ProcessInstance.ProcessDefine();
        def.setName(name);
        def.setDisplayName(name);
        def.setType("approval");
        def.setState(1);
        def.setVersion(1);
        def.setContent(content.getBytes(StandardCharsets.UTF_8));
        repo.addDefine(def);
        return def;
    }

    private ProcessTask applyTask(ProcessInstance.ProcessDefine def) {
        ProcessInstance instance = engine.startProcessInstanceById(def.getId(), "user1", FlowData.create());
        return repo.findDoingTasks(instance.getInstanceId(), new String[]{}).get(0);
    }

    private Map<String, Object> candidatePage(Long taskId) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("processTaskId", taskId);
        args.put("pageNum", 1);
        args.put("pageSize", 10);
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) facade.flow("processTask/candidatePage", args);
        return result;
    }

    @Test
    public void configuredButEmptyDoesNotFallbackToAllUsers() throws Exception {
        String content = new String(Files.readAllBytes(
                Paths.get("src/test/resources/flows/12-candidate-page.json")), StandardCharsets.UTF_8)
                .replace("\"candidateUsers\": \"userA,userB\"", "\"candidateUsers\": \"\"")
                .replace("\"candidateGroups\": \"finance\"", "\"candidateGroups\": \"missing\"");
        ProcessInstance.ProcessDefine def = registerContent("candidate-empty", content);
        AtomicInteger searches = new AtomicInteger();
        facade.setUserSearchProvider(new IUserSearchProvider() {
            @Override
            public PageResult<Map<String, Object>> page(PageQuery query) {
                searches.incrementAndGet();
                return PageResult.of(1, 10, 1, Collections.singletonList(
                        Collections.singletonMap("id", "all-user")));
            }

            @Override
            public Map<String, Object> findById(String userId) {
                return null;
            }
        });
        Map<String, Object> result = candidatePage(applyTask(def).getTaskId());
        assertEquals(Integer.valueOf(0), result.get("code"));
        Map<?, ?> data = (Map<?, ?>) result.get("data");
        assertEquals(0, data.get("recordCount"));
        assertTrue(((List<?>) data.get("rows")).isEmpty());
        assertEquals(0, searches.get());
    }

    @Test
    public void unconfiguredStillFallsBackToUserSearch() throws Exception {
        String content = new String(Files.readAllBytes(
                Paths.get("src/test/resources/flows/01-simple.json")), StandardCharsets.UTF_8);
        ProcessInstance.ProcessDefine def = registerContent("candidate-unconfigured", content);
        AtomicInteger searches = new AtomicInteger();
        facade.setUserSearchProvider(new IUserSearchProvider() {
            @Override
            public PageResult<Map<String, Object>> page(PageQuery query) {
                searches.incrementAndGet();
                return PageResult.of(1, 10, 1, Collections.singletonList(
                        Collections.singletonMap("id", "all-user")));
            }

            @Override
            public Map<String, Object> findById(String userId) {
                return null;
            }
        });
        Map<String, Object> result = candidatePage(applyTask(def).getTaskId());
        assertEquals(Integer.valueOf(0), result.get("code"));
        Map<?, ?> data = (Map<?, ?>) result.get("data");
        assertEquals(1, data.get("recordCount"));
        assertEquals(1, searches.get());
    }
}
