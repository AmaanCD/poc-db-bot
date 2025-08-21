package com.db.bot.controller;


import com.db.bot.service.PromptService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class Controller {

    @Autowired
    private PromptService promptService;

    @GetMapping("/test")
    public String test(){
        return "Hello, this is a test endpoint!";
    }

    @PostMapping("/query")
    public ResponseEntity<?> generateQuery(@RequestBody Map<String, String> body) {
        String userPrompt = body.get("prompt");
        if (userPrompt == null || userPrompt.isEmpty()) {
            return ResponseEntity.badRequest().body("Prompt is required");
        }
        try {
            Object result = promptService.handlePrompt(userPrompt);
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(e.getMessage());
        }
    }
}

