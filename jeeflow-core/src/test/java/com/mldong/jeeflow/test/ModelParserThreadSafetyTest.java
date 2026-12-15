package com.mldong.jeeflow.test;

import com.mldong.jeeflow.Configuration;
import com.mldong.jeeflow.Context;
import com.mldong.jeeflow.context.SimpleContext;
import com.mldong.jeeflow.core.ServiceContext;
import com.mldong.jeeflow.model.NodeModel;
import com.mldong.jeeflow.model.ProcessModel;
import com.mldong.jeeflow.model.TaskModel;
import com.mldong.jeeflow.model.logicflow.LfEdge;
import com.mldong.jeeflow.model.logicflow.LfNode;
import com.mldong.jeeflow.parser.ModelParser;
import com.mldong.jeeflow.parser.impl.TaskParser;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * issues/262 并发实测顺带揪出的 Java 引擎并发缺陷：节点解析器是 ServiceContext 单例，
 * {@code AbstractNodeParser.nodeModel} 是可变的共享字段，ModelParser 不互斥地
 * parse→getModel ⇒ 并发发起时模型互相覆盖/出边重复，StartModel 两条同边建出两条 apply 待办，
 * EndProcessHandler 报"存在未完成的主办任务"。
 */
public class ModelParserThreadSafetyTest {

    private Context savedContext;

    /** 延时任务解析器：暴露并发进入 parse 的次数（修前多线程必 >1，修后必须恒 1）。 */
    public static class ProbeTaskParser extends TaskParser {
        static final AtomicInteger IN_PARSE = new AtomicInteger();
        static final AtomicInteger MAX_OVERLAP = new AtomicInteger();

        @Override
        public void parse(LfNode lfNode, List<LfEdge> edges) {
            int now = IN_PARSE.incrementAndGet();
            MAX_OVERLAP.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(20);
                super.parse(lfNode, edges);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            } finally {
                IN_PARSE.decrementAndGet();
            }
        }

        static void reset() {
            IN_PARSE.set(0);
            MAX_OVERLAP.set(0);
        }
    }

    @Before
    public void setUp() {
        savedContext = ServiceContext.getContext();
        SimpleContext ctx = new SimpleContext();
        new Configuration(ctx);
        ctx.put("json", new TestJsonProvider());
        // 覆盖 "task" 为可观测并发度的解析器实例（仍走 ModelParser 同一路径）
        ctx.put("task", ProbeTaskParser.class);
        ProbeTaskParser.reset();
    }

    @After
    public void tearDown() {
        if (savedContext != null) {
            ServiceContext.setContext(savedContext);
        }
    }

    private static final String FLOW = ("{'name':'i262-parse','displayName':'并发解析','type':'6',"
            + "'nodes':["
            + "{'id':'start','type':'snaker:start','x':1,'y':1,'properties':{},'text':{'value':'开始'}},"
            + "{'id':'apply','type':'snaker:task','x':1,'y':2,"
            + "'properties':{'assignee':'applicant','autoExecute':'N','taskType':'Major','performType':'ANY'},"
            + "'text':{'value':'发起申请'}},"
            + "{'id':'end','type':'snaker:end','x':1,'y':3,'properties':{},'text':{'value':'结束'}}],"
            + "'edges':["
            + "{'id':'e1','sourceNodeId':'start','targetNodeId':'apply','properties':{}},"
            + "{'id':'e2','sourceNodeId':'apply','targetNodeId':'end','properties':{}}]}")
            .replace('\'', '"');

    @Test
    public void concurrentParseUsesParserMutuallyExclusivelyAndKeepsEdgesIntact() throws Exception {
        final int threads = 8;
        final CountDownLatch ready = new CountDownLatch(threads);
        final CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<ProcessModel>> fs = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                fs.add(pool.submit((Callable<ProcessModel>) () -> {
                    ready.countDown();
                    assertTrue(go.await(5, TimeUnit.SECONDS));
                    return ModelParser.parse(FLOW.getBytes(StandardCharsets.UTF_8));
                }));
            }
            assertTrue("线程未就绪", ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            for (Future<ProcessModel> f : fs) {
                ProcessModel m = f.get(10, TimeUnit.SECONDS);
                assertNotNull(m);
                assertEquals("节点数应为 3", 3, m.getNodes().size());
                NodeModel start = m.getNode("start");
                assertNotNull(start);
                assertEquals("start 应恰有 1 条出边（并发覆盖会把同边加两次）", 1, start.getOutputs().size());
                NodeModel apply = m.getNode("apply");
                assertNotNull(apply);
                assertTrue(apply instanceof TaskModel);
                assertEquals("apply", apply.getName());
                assertEquals("apply 应恰有 1 条出边", 1, apply.getOutputs().size());
            }
            assertEquals("并发进入 parse 的峰值应为 1（串行使用单例解析器）", 1,
                    ProbeTaskParser.MAX_OVERLAP.get());
        } finally {
            pool.shutdownNow();
        }
    }
}
