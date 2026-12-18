package com.circleup.demo.controller;

import java.util.List;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.circleup.demo.model.RuleCategory;
import com.circleup.demo.model.RuleModel;
import com.circleup.demo.model.RuleScope;
import com.circleup.demo.service.RuleService;

@RestController
@RequestMapping("/api/rules")
public class RuleController {
    private final RuleService ruleservice;

    public RuleController(RuleService ruleservice) {
        this.ruleservice = ruleservice;
    }

    @PostMapping("/create")
    public RuleModel createRule(@RequestBody RuleModel ruleModel) {
        return ruleservice.createRule(ruleModel);

    }
    
    @GetMapping("/all")
    public List<RuleModel> getAllRules() {
        return ruleservice.getAllRules();
    }
    
    @GetMapping("/{id}")
    public RuleModel getRuleById(@PathVariable Long id) {
        return ruleservice.getRuleById(id);
    }

    @PutMapping("/{id}")
    public RuleModel updateRule(@PathVariable Long id, @RequestBody RuleModel ruleModel) {
        return ruleservice.updateRule(id, ruleModel);
    }
    
    @DeleteMapping("/{id}")
    public String  deleteRule(@PathVariable Long id) {
        return ruleservice.deleteRule(id);
    }

    @GetMapping("/category/{category}")
        public List<RuleModel> getRulesByCategory(@PathVariable("category") RuleCategory rulecategory){
            return ruleservice.getRulesByCategory(rulecategory);
        }

    @GetMapping("/scope/{scope}")
        public List<RuleModel> getRulesByScope(@PathVariable("scope") RuleScope rulescope){
            return ruleservice.getRulesByScope(rulescope);
        }

    @GetMapping("/effective")
        public List<RuleModel> getEffectiveRules(@RequestParam String region, @RequestParam String organization) {
            return ruleservice.getEffectiveRules(region, organization);
        }
}
