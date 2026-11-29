package com.mldong.jeeflow.interceptor.impl;

import com.mldong.jeeflow.core.ServiceContext;
import com.mldong.jeeflow.domain.Candidate;
import com.mldong.jeeflow.interceptor.CandidateHandler;
import com.mldong.jeeflow.model.TaskModel;
import com.mldong.jeeflow.spi.IOrgUserProvider;

import java.util.ArrayList;
import java.util.List;

public class DeptLeaderCandidateHandler implements CandidateHandler {

    @Override
    public List<Candidate> handle(TaskModel taskModel) {
        return resolve(taskModel, false);
    }

    static List<Candidate> resolve(TaskModel taskModel, boolean mainLeader) {
        List<Candidate> candidates = new ArrayList<>();
        if (taskModel == null) return candidates;
        IOrgUserProvider provider = ServiceContext.find(IOrgUserProvider.class);
        if (provider == null) return candidates;
        for (String deptId : CandidateSupport.splitValues(taskModel.getCandidateDeptIds())) {
            try {
                List<String> userIds = mainLeader
                        ? provider.findDeptMainLeaders(deptId)
                        : provider.findDeptLeaders(deptId);
                if (userIds != null) candidates.addAll(CandidateSupport.toCandidates(userIds));
            } catch (RuntimeException ignored) {
            }
        }
        return candidates.stream().distinct().collect(java.util.stream.Collectors.toList());
    }
}
