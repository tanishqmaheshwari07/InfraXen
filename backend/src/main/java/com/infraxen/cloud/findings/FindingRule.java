package com.infraxen.cloud.findings;

import java.util.List;

public interface FindingRule {

    String ruleId();

    List<EvaluatedFinding> evaluate(FindingEvaluationContext context);
}
