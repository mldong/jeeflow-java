package com.mldong.jeeflow.interceptor.impl;

import com.mldong.jeeflow.core.ServiceContext;
import com.mldong.jeeflow.domain.Candidate;
import com.mldong.jeeflow.interceptor.CandidateHandler;
import com.mldong.jeeflow.model.TaskModel;
import com.mldong.jeeflow.spi.IPostUserProvider;

import java.util.ArrayList;
import java.util.List;

public class PostCandidateHandler implements CandidateHandler {

    @Override
    public List<Candidate> handle(TaskModel taskModel) {
        List<Candidate> candidates = new ArrayList<>();
        if (taskModel == null) return candidates;
        IPostUserProvider provider = ServiceContext.find(IPostUserProvider.class);
        if (provider == null) return candidates;
        for (String postCode : CandidateSupport.splitValues(taskModel.getCandidatePosts())) {
            try {
                List<String> userIds = provider.findByPost(postCode);
                if (userIds != null) candidates.addAll(CandidateSupport.toCandidates(userIds));
            } catch (RuntimeException ignored) {
            }
        }
        return candidates.stream().distinct().collect(java.util.stream.Collectors.toList());
    }
}
