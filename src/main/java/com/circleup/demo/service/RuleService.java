package com.circleup.demo.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Service;

import com.circleup.demo.model.RuleCategory;
import com.circleup.demo.model.RuleModel;
import com.circleup.demo.model.RuleScope;

@Service
public class RuleService {
    private final HashMap<Long,RuleModel> ruleMap=new HashMap<>();
    private final AtomicLong id=new AtomicLong();

    public RuleModel createRule(RuleModel ruleModel){
        ruleModel.setId(id.incrementAndGet());
        ruleMap.put(ruleModel.getId(),ruleModel);
        return ruleModel;
    }
    public List<RuleModel> getAllRules(){
        return new ArrayList<>(ruleMap.values());
    }
    public RuleModel getRuleById(Long id){
        if(ruleMap.containsKey(id)){
            return ruleMap.get(id);
        }
        throw new NoSuchElementException("Rule not found");
    }
    public RuleModel updateRule(Long id,RuleModel ruleModel){
        if(ruleMap.containsKey(id)){
            ruleModel.setId(id);
            ruleMap.put(id,ruleModel);
            return ruleModel;
        }
        throw new NoSuchElementException("Rule not found");
    }
    public String deleteRule(Long id){
        if(ruleMap.containsKey(id)){
            ruleMap.remove(id);
            return "Deleted Rules";
        }
        throw new NoSuchElementException("Rule not found");
    }
    public List<RuleModel> getRulesByCategory(RuleCategory category){
        List<RuleModel> rules=new ArrayList<>();
        for(RuleModel rule: ruleMap.values()){
            if(rule.getCategory().equals(category)){
                rules.add(rule);
            }
        }
        return rules;
    }
    public List<RuleModel> getRulesByScope(RuleScope scope){
        List<RuleModel> rules=new ArrayList<>();
        for(RuleModel rule: ruleMap.values()){
            if(rule.getScope().equals(scope)){
                rules.add(rule);
            }
        }
        return rules;
    }
     public List<RuleModel> getEffectiveRules(String region,String organization){
        HashMap<String, RuleModel> map=new HashMap<>();
        
        for(RuleModel rule: ruleMap.values()){
            if(rule.getScope().equals(RuleScope.GLOBAL))
                map.put(rule.getRuleKey(),rule);      
        }
        for(RuleModel rule: ruleMap.values()){
           if (rule.getScope().equals(RuleScope.REGION) &&
            rule.getScopeReference() != null &&
            rule.getScopeReference().equals(region)) {
             map.put(rule.getRuleKey(), rule);
            }
        }
         for(RuleModel rule: ruleMap.values()){
             if (rule.getScope().equals(RuleScope.ORGANIZATION) &&
            rule.getScopeReference() != null &&
            rule.getScopeReference().equals(organization)) {
             map.put(rule.getRuleKey(), rule);
            }
        }
        return new ArrayList<>(map.values());
     }
}
