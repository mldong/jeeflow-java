package com.mldong.jeeflow.interceptor.impl;

import com.mldong.jeeflow.core.ServiceContext;
import com.mldong.jeeflow.domain.Candidate;
import com.mldong.jeeflow.interceptor.CandidateHandler;
import com.mldong.jeeflow.model.TaskModel;
import com.mldong.jeeflow.spi.IOrgUserProvider;

import java.util.ArrayList;
import java.util.List;

public class GlobalCandidateHandler implements CandidateHandler {

    @Override
    public List<Candidate> handle(TaskModel taskModel) {
        List<Candidate> candidates = new ArrayList<>();
        if (taskModel == null) return candidates;
        candidates.addAll(CandidateSupport.toCandidates(
                CandidateSupport.splitValues(taskModel.getCandidateUsersValue())));
        IOrgUserProvider orgProvider = ServiceContext.find(IOrgUserProvider.class);
        if (orgProvider != null) {
            for (String roleCode : CandidateSupport.splitValues(taskModel.getCandidateGroupsValue())) {
                try {
                    List<String> userIds = orgProvider.findByRole(roleCode);
                    if (userIds != null) candidates.addAll(CandidateSupport.toCandidates(userIds));
                } catch (RuntimeException ignored) {
                }
            }
        }
        return candidates.stream().distinct().collect(java.util.stream.Collectors.toList());
    }
}
