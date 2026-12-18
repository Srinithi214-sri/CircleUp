
package com.circleup.demo.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class RuleModel {
    private Long id;
    private String ruleKey;
    private RuleCategory category;
    private String value;
    private RuleScope scope;
    private String scopeReference;
    private Boolean enabled;
}
