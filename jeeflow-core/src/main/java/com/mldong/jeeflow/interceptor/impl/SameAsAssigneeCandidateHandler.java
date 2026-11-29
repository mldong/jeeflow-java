package com.mldong.jeeflow.interceptor.impl;

import com.mldong.jeeflow.core.Execution;
import com.mldong.jeeflow.domain.Candidate;
import com.mldong.jeeflow.handler.impl.CreateTaskHandler;
import com.mldong.jeeflow.interceptor.CandidateHandler;
import com.mldong.jeeflow.model.NodeModel;
import com.mldong.jeeflow.model.TaskModel;

import java.util.List;

public class SameAsAssigneeCandidateHandler implements CandidateHandler {

    @Override
    public List<Candidate> handle(TaskModel taskModel) {
        return java.util.Collections.emptyList();
    }

    @Override
    public List<Candidate> handle(TaskModel taskModel, Execution execution) {
        if (taskModel == null || execution == null) return java.util.Collections.emptyList();
        NodeModel previous = execution.getNodeModel();
        execution.setNodeModel(taskModel);
        try {
            return CandidateSupport.toCandidates(
                    CreateTaskHandler.resolveDefaultActors(taskModel, execution));
        } finally {
            execution.setNodeModel(previous);
        }
    }
}
