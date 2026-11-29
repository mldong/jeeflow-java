package com.mldong.jeeflow.interceptor.impl;

import com.mldong.jeeflow.domain.Candidate;
import com.mldong.jeeflow.interceptor.CandidateHandler;
import com.mldong.jeeflow.model.TaskModel;

import java.util.List;

public class DeptMainLeaderCandidateHandler implements CandidateHandler {

    @Override
    public List<Candidate> handle(TaskModel taskModel) {
        return DeptLeaderCandidateHandler.resolve(taskModel, true);
    }
}
