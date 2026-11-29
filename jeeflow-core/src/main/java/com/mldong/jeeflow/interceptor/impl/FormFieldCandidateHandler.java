package com.mldong.jeeflow.interceptor.impl;

import com.mldong.jeeflow.core.Execution;
import com.mldong.jeeflow.domain.Candidate;
import com.mldong.jeeflow.interceptor.CandidateHandler;
import com.mldong.jeeflow.model.TaskModel;

import java.util.List;

public class FormFieldCandidateHandler implements CandidateHandler {

    @Override
    public List<Candidate> handle(TaskModel taskModel) {
        return java.util.Collections.emptyList();
    }

    @Override
    public List<Candidate> handle(TaskModel taskModel, Execution execution) {
        if (taskModel == null || execution == null) return java.util.Collections.emptyList();
        Object value = CandidateSupport.findFieldValue(execution.getArgs(), taskModel.getName());
        return CandidateSupport.toCandidates(CandidateSupport.splitValues(value));
    }
}
