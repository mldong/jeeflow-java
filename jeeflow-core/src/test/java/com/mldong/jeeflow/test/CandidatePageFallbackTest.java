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
        return candidatePage(taskId, Collections.emptyMap());
    }

    private Map<String, Object> candidatePage(Long taskId, Map<String, Object> extra) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("processTaskId", taskId);
        args.put("pageNum", 1);
        args.put("pageSize", 10);
        args.putAll(extra);
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) facade.flow("processTask/candidatePage", args);
        return result;
    }

    @Test
    public void candidateBranchRepaginatesAndFiltersKeywords() throws Exception {
        StringBuilder users = new StringBuilder();
        for (int i = 1; i <= 13; i++) {
            if (i > 1) users.append(',');
            users.append('u').append(i);
        }
        String content = new String(Files.readAllBytes(
                Paths.get("src/test/resources/flows/12-candidate-page.json")), StandardCharsets.UTF_8)
                .replace("\"candidateUsers\": \"userA,userB\"", "\"candidateUsers\": \"" + users + "\"")
                .replace("\"candidateGroups\": \"finance\"", "\"candidateGroups\": \"missing\"");
        ProcessInstance.ProcessDefine def = registerContent("candidate-paging", content);
        Long taskId = applyTask(def).getTaskId();

        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("pageNum", 2);
        extra.put("pageSize", 5);
        Map<?, ?> data = (Map<?, ?>) candidatePage(taskId, extra).get("data");
        assertEquals(2, data.get("pageNum"));
        assertEquals(5, data.get("pageSize"));
        assertEquals(13, data.get("recordCount"));
        assertEquals(3, data.get("totalPage"));
        assertEquals(java.util.Arrays.asList("u6", "u7", "u8", "u9", "u10"), rowIds(data));

        Map<String, Object> kwArgs = new LinkedHashMap<>();
        kwArgs.put("keywords", "U1");
        kwArgs.put("pageNum", 2);
        kwArgs.put("pageSize", 2);
        Map<?, ?> filtered = (Map<?, ?>) candidatePage(taskId, kwArgs).get("data");
        assertEquals(5, filtered.get("recordCount"));
        assertEquals(3, filtered.get("totalPage"));
        assertEquals(java.util.Arrays.asList("u11", "u12"), rowIds(filtered));

        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("m_LIKE_realName", "u1");
        Map<?, ?> legacyData = (Map<?, ?>) candidatePage(taskId, legacy).get("data");
        assertEquals(13, legacyData.get("recordCount"));

        String emptyContent = content.replace("\"candidateUsers\": \"" + users + "\"", "\"candidateUsers\": \"\"");
        ProcessInstance.ProcessDefine emptyDef = registerContent("candidate-paging-empty", emptyContent);
        Map<String, Object> emptyArgs = new LinkedHashMap<>();
        emptyArgs.put("pageNum", 2);
        emptyArgs.put("pageSize", 5);
        Map<?, ?> emptyData = (Map<?, ?>) candidatePage(applyTask(emptyDef).getTaskId(), emptyArgs).get("data");
        assertEquals(2, emptyData.get("pageNum"));
        assertEquals(5, emptyData.get("pageSize"));
        assertEquals(0, emptyData.get("recordCount"));
        assertTrue(((List<?>) emptyData.get("rows")).isEmpty());
    }

    @Test
    public void searchLegPassesKeywordsToProvider() throws Exception {
        String content = new String(Files.readAllBytes(
                Paths.get("src/test/resources/flows/01-simple.json")), StandardCharsets.UTF_8);
        ProcessInstance.ProcessDefine def = registerContent("candidate-search-keywords", content);
        final String[] seen = new String[1];
        facade.setUserSearchProvider(new IUserSearchProvider() {
            @Override
            public PageResult<Map<String, Object>> page(PageQuery query) {
                seen[0] = query.getKeywords();
                return PageResult.of(query.getPageNum(), query.getPageSize(), 0, Collections.emptyList());
            }

            @Override
            public Map<String, Object> findById(String userId) {
                return null;
            }
        });
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("keywords", " 张三 ");
        assertEquals(0, candidatePage(applyTask(def).getTaskId(), extra).get("code"));
        assertEquals("张三", seen[0]);
    }

    @SuppressWarnings("unchecked")
    private static List<String> rowIds(Map<?, ?> data) {
        List<String> ids = new java.util.ArrayList<>();
        for (Object row : (List<?>) data.get("rows")) {
            ids.add(String.valueOf(((Map<String, Object>) row).get("id")));
        }
        return ids;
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
