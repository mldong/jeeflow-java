package com.mldong.jeeflow.test;

import com.mldong.jeeflow.context.SimpleContext;
import com.mldong.jeeflow.core.Execution;
import com.mldong.jeeflow.core.ServiceContext;
import com.mldong.jeeflow.domain.Candidate;
import com.mldong.jeeflow.domain.FlowData;
import com.mldong.jeeflow.domain.ProcessInstance;
import com.mldong.jeeflow.enums.FlowConst;
import com.mldong.jeeflow.interceptor.CandidateHandler;
import com.mldong.jeeflow.interceptor.impl.DeptLeaderCandidateHandler;
import com.mldong.jeeflow.interceptor.impl.DeptMainLeaderCandidateHandler;
import com.mldong.jeeflow.interceptor.impl.CandidateSupport;
import com.mldong.jeeflow.interceptor.impl.FormFieldCandidateHandler;
import com.mldong.jeeflow.interceptor.impl.GlobalCandidateHandler;
import com.mldong.jeeflow.interceptor.impl.PostCandidateHandler;
import com.mldong.jeeflow.interceptor.impl.SameAsAssigneeCandidateHandler;
import com.mldong.jeeflow.metadata.HandlerMeta;
import com.mldong.jeeflow.metadata.HandlerRegistry;
import com.mldong.jeeflow.model.ProcessModel;
import com.mldong.jeeflow.model.TaskModel;
import com.mldong.jeeflow.spi.IOrgUserProvider;
import com.mldong.jeeflow.spi.IPostUserProvider;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class CandidateHandlerTest {

    @Before
    public void setUp() {
        ServiceContext.setContext(new SimpleContext());
        ServiceContext.put("org", new IOrgUserProvider() {
            @Override
            public List<String> findDeptLeaders(String deptId) {
                if ("D1".equals(deptId)) return Arrays.asList("leader1", "leader2");
                if ("D2".equals(deptId)) return Arrays.asList("leader2", "leader3");
                if ("BAD".equals(deptId)) throw new RuntimeException("bad dept");
                return null;
            }

            @Override
            public List<String> findDeptMainLeaders(String deptId) {
                if ("D1".equals(deptId)) return Arrays.asList("boss1", "boss2");
                if ("D2".equals(deptId)) return Arrays.asList("boss2", "boss3");
                if ("BAD".equals(deptId)) throw new RuntimeException("bad dept");
                return null;
            }

            @Override
            public List<String> findByRole(String roleCode) {
                if ("R1".equals(roleCode)) return Arrays.asList("role1", "role2");
                if ("R2".equals(roleCode)) return Arrays.asList("role2", "role3");
                return null;
            }
        });
        ServiceContext.put("post", new IPostUserProvider() {
            @Override
            public List<String> findByPost(String postCode) {
                if ("P1".equals(postCode)) return Arrays.asList("post1", "post2");
                if ("P2".equals(postCode)) return Arrays.asList("post2", "post3");
                if ("BAD".equals(postCode)) throw new RuntimeException("bad post");
                return null;
            }
        });
    }

    private TaskModel model(String name) {
        TaskModel model = new TaskModel();
        model.setName(name);
        return model;
    }

    private Execution execution(FlowData args) {
        ProcessInstance instance = new ProcessInstance();
        instance.setOperator("applicant1");
        instance.setVariables(args == null ? FlowData.create() : args.copy());
        Execution execution = new Execution();
        execution.setProcessInstance(instance);
        execution.setArgs(args == null ? FlowData.create() : args.copy());
        execution.setOperator("operator1");
        return execution;
    }

    private List<String> ids(List<Candidate> candidates) {
        List<String> ids = new ArrayList<>();
        for (Candidate candidate : candidates) ids.add(candidate.getActorId());
        return ids;
    }

    @Test
    public void globalCandidateHandlerMergesUsersAndRoles() {
        TaskModel model = model("review");
        model.getExt().put("candidateUsers", "user1,user2");
        model.getExt().put("candidateGroups", "R1,R2");
        assertEquals(Arrays.asList("user1", "user2", "role1", "role2", "role3"),
                ids(new GlobalCandidateHandler().handle(model)));
    }

    @Test
    public void globalCandidateHandlerReadsUserAndRoleArrays() {
        TaskModel model = model("review");
        model.getExt().put("candidateUsers", Arrays.asList("user1", "user2", "user1"));
        model.getExt().put("candidateGroups", Arrays.asList("R1", "R2"));
        assertEquals(Arrays.asList("user1", "user2", "role1", "role2", "role3"),
                ids(new GlobalCandidateHandler().handle(model)));
        assertTrue(CandidateSupport.hasCandidateSource(model));
        model.getExt().put("candidateUsers", Collections.emptyList());
        model.getExt().put("candidateGroups", new String[0]);
        assertFalse(CandidateSupport.hasCandidateSource(model));
    }

    @Test
    public void postCandidateHandlerMergesAndSkipsFailure() {
        TaskModel model = model("review");
        model.getExt().put("candidatePosts", Arrays.asList("P1", "P2", "BAD"));
        assertEquals(Arrays.asList("post1", "post2", "post3"),
                ids(new PostCandidateHandler().handle(model)));
    }

    @Test
    public void deptCandidateHandlersRespectLeaderType() {
        TaskModel model = model("review");
        model.getExt().put("candidateDeptIds", "D1,D2,BAD");
        assertEquals(Arrays.asList("leader1", "leader2", "leader3"),
                ids(new DeptLeaderCandidateHandler().handle(model)));
        assertEquals(Arrays.asList("boss1", "boss2", "boss3"),
                ids(new DeptMainLeaderCandidateHandler().handle(model)));
    }

    @Test
    public void formFieldCandidateHandlerUsesFourTierLookup() {
        TaskModel model = model("task_01");
        FlowData args = FlowData.create()
                .set("f_task_01", "u1,u2")
                .set("task_01", "wrong")
                .set("f_task", "wrong2")
                .set("task", "wrong3");
        assertEquals(Arrays.asList("u1", "u2"),
                ids(new FormFieldCandidateHandler().handle(model, execution(args))));

        model.setName("dept#approver");
        args = FlowData.create().set("approver", "u3").set("f_approver", "wrong");
        assertEquals(Collections.singletonList("u3"),
                ids(new FormFieldCandidateHandler().handle(model, execution(args))));
    }

    @Test
    public void formFieldCandidateHandlerDoesNotSplitArrayElementsAgain() {
        TaskModel model = model("review");
        FlowData args = FlowData.create().set("f_review", Arrays.asList("u1,u2", "u3"));
        assertEquals(Arrays.asList("u1,u2", "u3"),
                ids(new FormFieldCandidateHandler().handle(model, execution(args))));
    }

    @Test
    public void sameAsAssigneeUsesDefaultActorResolutionOnly() {
        TaskModel model = model("review");
        model.setAssignee("applicant,leader");
        FlowData args = FlowData.create().set(FlowConst.NEXT_NODE_OPERATOR, "wrong");
        assertEquals(Arrays.asList("applicant1", "leader"),
                ids(new SameAsAssigneeCandidateHandler().handle(model, execution(args))));

        model.setAssignee(null);
        model.setAssignmentHandler("com.mldong.jeeflow.interceptor.impl.OperatorAssignmentHandler");
        assertEquals(Collections.singletonList("applicant1"),
                ids(new SameAsAssigneeCandidateHandler().handle(model, execution(args))));
    }

    @Test
    public void processModelUnionsConfiguredHandlerAndDefaultSources() {
        TaskModel model = model("review");
        model.setCandidateHandler(PostCandidateHandler.class.getName());
        model.getExt().put("candidateUsers", "user1");
        model.getExt().put("candidatePosts", "P1");
        ProcessModel processModel = new ProcessModel();
        assertEquals(Arrays.asList("post1", "post2", "user1"),
                ids(processModel.getCandidates(model, execution(null))));
    }

    @Test
    public void candidateMetadataContainsSixLoadableHandlers() throws Exception {
        HandlerRegistry registry = new HandlerRegistry();
        List<HandlerMeta> metas = registry.listHandlers(CandidateHandler.class);
        assertEquals(6, metas.size());
        List<String> names = new ArrayList<>();
        for (HandlerMeta meta : metas) {
            names.add(meta.getClassName());
            assertTrue(Class.forName(meta.getClassName()).newInstance() instanceof CandidateHandler);
        }
        assertEquals(Arrays.asList(
                "com.mldong.jeeflow.interceptor.impl.GlobalCandidateHandler",
                "com.mldong.jeeflow.interceptor.impl.PostCandidateHandler",
                "com.mldong.jeeflow.interceptor.impl.DeptLeaderCandidateHandler",
                "com.mldong.jeeflow.interceptor.impl.DeptMainLeaderCandidateHandler",
                "com.mldong.jeeflow.interceptor.impl.SameAsAssigneeCandidateHandler",
                "com.mldong.jeeflow.interceptor.impl.FormFieldCandidateHandler"), names);
    }

    @Test
    public void candidateSourceDetectionSeparatesUnconfiguredAndEmpty() {
        TaskModel model = model("review");
        assertFalse(com.mldong.jeeflow.interceptor.impl.CandidateSupport.hasCandidateSource(model));
        model.getExt().put("candidatePosts", "missing");
        assertTrue(com.mldong.jeeflow.interceptor.impl.CandidateSupport.hasCandidateSource(model));
    }
}
