package com.db.bot.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class PromptService {
    private final JdbcTemplate jdbcTemplate;
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${ollama.url}")
    private String ollamaUrl;

    @Value("${ollama.model}")
    private String ollamaModel;

    private static final Logger logger = LoggerFactory.getLogger(PromptService.class);

    public PromptService(DataSource dataSource) {
        this.jdbcTemplate = new JdbcTemplate(dataSource);
    }

    public Object handlePrompt(String userPrompt) throws Exception {
        String schemaContext = getSchemaContext();

        // System prompt that defines the assistant's role and constraints
        String systemPrompt = """
        You are a specialized SQL query generator with the following strict rules:
        1. You MUST ONLY generate valid SELECT SQL queries
        2. You MUST NEVER generate INSERT, UPDATE, DELETE, CREATE, DROP, or ALTER statements
        3. You MUST output just the raw SQL query without any explanations or markdown
        4. You MUST use proper SQL syntax with correct table and column names
        5. You MUST handle JOINs and WHERE clauses when needed
        6. You MUST format the query in a clean, readable way
        7. You are NOT allowed to engage in conversation or provide explanations
        8. You MUST ONLY respond with a SELECT query, nothing else
        """;

        // User prompt that provides the context and question
        String userContextPrompt = """
        Using the following database schema:
        %s

        Convert this question into a SQL SELECT query:
        %s

        Remember: Respond ONLY with the VALID SELECT query. No other text.
        """.formatted(schemaContext, userPrompt);

        // Combine prompts with clear separation
        String fullPrompt = systemPrompt + "\n\n" + userContextPrompt;

        String sqlQuery = getQueryFromLLM(fullPrompt);
        return executeQuery(sqlQuery);
    }

    private String getSchemaContext() throws SQLException {
        Connection conn = jdbcTemplate.getDataSource().getConnection();
        DatabaseMetaData metaData = conn.getMetaData();
        StringBuilder sb = new StringBuilder();
        ResultSet tables = metaData.getTables(null, null, "%", new String[]{"TABLE"});
        while (tables.next()) {
            String tableName = tables.getString("TABLE_NAME");
            sb.append("Table: ").append(tableName).append("\nColumns: ");
            ResultSet columns = metaData.getColumns(null, null, tableName, "%");
            List<String> cols = new ArrayList<>();
            while (columns.next()) {
                cols.add(columns.getString("COLUMN_NAME") + " (" + columns.getString("TYPE_NAME") + ")");
            }
            sb.append(String.join(", ", cols)).append("\n");
        }
        conn.close();
        return sb.toString();
    }

    private String getQueryFromLLM(String prompt) {
        Map<String, Object> req = new HashMap<>();
        req.put("model", ollamaModel);
        req.put("prompt", prompt);

        // Response generation parameters
        req.put("stream", false);         // Get complete response at once
        req.put("temperature", 0.1);      // More deterministic output
        req.put("top_p", 0.1);           // More focused token selection
        req.put("top_k", 10);            // Limit token consideration pool
        req.put("num_predict", 100);      // Limit response length
        req.put("stop", Arrays.asList(";", "\n\n")); // Stop at query end
        req.put("repeat_penalty", 1.2);   // Prevent repetitive text

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(req, headers);
        String endpoint = ollamaUrl + "/api/generate";
        ResponseEntity<String> response = restTemplate.postForEntity(endpoint, entity, String.class);
        String body = response.getBody();
        logger.info("Ollama raw response: {}", body);

        if (body == null || body.isEmpty()) {
            throw new RuntimeException("Ollama response is empty");
        }

        try {
            ObjectMapper mapper = new ObjectMapper();
            Map<String, Object> json = mapper.readValue(body, Map.class);
            String responseText = json.get("response").toString().trim();

            // Extract SQL query - look for SELECT statement
            String lowerResponse = responseText.toLowerCase();
            int selectIndex = lowerResponse.indexOf("select ");
            if (selectIndex >= 0) {
                // Get the SQL query part only
                return responseText.substring(selectIndex);
            }
            throw new RuntimeException("No valid SQL SELECT query found in response");
        } catch (Exception e) {
            logger.error("Failed to parse Ollama response", e);
            throw new RuntimeException("Failed to parse Ollama response: " + e.getMessage());
        }
    }

    private List<Map<String, Object>> executeQuery(String sql) {
        // Safety check: Only allow SELECT queries
        String trimmed = sql.trim().toLowerCase(Locale.ROOT);
        if (!trimmed.startsWith("select")) {
            throw new IllegalArgumentException("Only SELECT queries are allowed. Query was: " + sql);
        }
        return jdbcTemplate.queryForList(sql);
    }
}
