package com.mldong.jeeflow.interceptor.impl;

import com.mldong.jeeflow.domain.Candidate;
import com.mldong.jeeflow.domain.FlowData;
import com.mldong.jeeflow.model.TaskModel;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CandidateSupport {

    private static final Pattern NUMBER_SUFFIX = Pattern.compile("^(.+?)_(\\d+)$");

    private CandidateSupport() {
    }

    public static List<Candidate> toCandidates(List<String> userIds) {
        List<Candidate> candidates = new ArrayList<>();
        if (userIds == null) return candidates;
        for (String userId : userIds) {
            String uid = trim(userId);
            if (!uid.isEmpty()) candidates.add(new Candidate(uid, uid, "user"));
        }
        return candidates;
    }

    public static List<String> splitValues(Object value) {
        List<String> values = new ArrayList<>();
        if (value == null) return values;
        if (value instanceof String) {
            for (String item : ((String) value).split(",")) {
                add(values, item);
            }
            return distinct(values);
        }
        if (value instanceof Collection) {
            for (Object item : (Collection<?>) value) {
                add(values, item);
            }
            return distinct(values);
        }
        if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                add(values, Array.get(value, i));
            }
            return distinct(values);
        }
        add(values, value);
        return distinct(values);
    }

    public static Object findFieldValue(FlowData args, String nodeKey) {
        if (args == null || nodeKey == null || nodeKey.isEmpty()) return null;
        if (args.containsKey("f_" + nodeKey)) return args.get("f_" + nodeKey);
        if (args.containsKey(nodeKey)) return args.get(nodeKey);
        int hash = nodeKey.lastIndexOf('#');
        if (hash >= 0 && hash < nodeKey.length() - 1) {
            String field = nodeKey.substring(hash + 1);
            if (args.containsKey(field)) return args.get(field);
            if (args.containsKey("f_" + field)) return args.get("f_" + field);
        }
        Matcher matcher = NUMBER_SUFFIX.matcher(nodeKey);
        if (matcher.matches()) {
            String base = matcher.group(1);
            if (args.containsKey("f_" + base)) return args.get("f_" + base);
            if (args.containsKey(base)) return args.get(base);
        }
        return null;
    }

    public static boolean hasCandidateSource(TaskModel model) {
        if (model == null) return false;
        if (isNotBlank(model.getCandidateUsersValue()) || isNotBlank(model.getCandidateGroupsValue())
                || isNotBlank(model.getCandidateHandler()) || isNotBlank(model.getCandidatePosts())
                || isNotBlank(model.getCandidateDeptIds())) {
            return true;
        }
        String handler = model.getCandidateHandler();
        return handler != null && handler.endsWith("SameAsAssigneeCandidateHandler")
                && (isNotBlank(model.getAssignee()) || isNotBlank(model.getAssignmentHandler()));
    }

    private static void add(List<String> values, Object value) {
        if (value == null) return;
        String text = trim(value);
        if (!text.isEmpty()) values.add(text);
    }

    private static List<String> distinct(List<String> values) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> result = new ArrayList<>();
        for (String value : values) {
            if (seen.add(value)) result.add(value);
        }
        return result;
    }

    private static String trim(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    private static boolean isNotBlank(Object value) {
        if (value == null) return false;
        if (value instanceof Collection) return !((Collection<?>) value).isEmpty();
        if (value.getClass().isArray()) return Array.getLength(value) > 0;
        return !trim(value).isEmpty();
    }
}
