package com.clashflow.cashflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:auth_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","cashflow.seed-demo-data=false","cashflow.redis-enabled=false"})
@AutoConfigureMockMvc
class WorkspaceLoginTest {
    static final String PASSWORD=UUID.randomUUID().toString();
    @DynamicPropertySource static void credentials(DynamicPropertyRegistry r){
        r.add("cashflow.auth.username",()->"test-admin");
        String hash=Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode(PASSWORD);
        r.add("cashflow.auth.password-hash",()->hash);
    }
    @Autowired MockMvc mvc; @Autowired ObjectMapper json;
    @Test void publicHealthButNoAnonymousBusinessData() throws Exception {
        mvc.perform(get("/api/v1/health")).andExpect(status().isOk());
        for(String path:new String[]{"/api/v1/galaxy/summary","/api/v1/sms/templates","/api/v1/contracts/overview","/api/v1/models/integrations"})
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }
    @Test void wrongPasswordDoesNotGrantAccessAndLogoutInvalidatesSession() throws Exception {
        var initial=mvc.perform(get("/api/v1/auth/session")).andExpect(jsonPath("$.authenticated").value(false)).andReturn();
        var anon=(MockHttpSession)initial.getRequest().getSession(false);String old=anon.getId();
        String token=json.readTree(initial.getResponse().getContentAsString()).get("csrf").asText();
        mvc.perform(post("/api/v1/auth/login").session(anon).header("X-CSRF-TOKEN",token).param("username","test-admin").param("password","wrong")).andExpect(status().isUnauthorized());
        var logged=mvc.perform(post("/api/v1/auth/login").session(anon).header("X-CSRF-TOKEN",token).param("username","test-admin").param("password",PASSWORD)).andExpect(status().isOk()).andReturn();
        var session=(MockHttpSession)logged.getRequest().getSession(false);assertNotEquals(old,session.getId());
        var current=mvc.perform(get("/api/v1/auth/session").session(session)).andExpect(jsonPath("$.username").value("test-admin")).andReturn();
        mvc.perform(post("/api/v1/auth/logout").session(session)).andExpect(status().isForbidden());
        String csrf=json.readTree(current.getResponse().getContentAsString()).get("csrf").asText();
        mvc.perform(post("/api/v1/auth/logout").session(session).header("X-CSRF-TOKEN",csrf)).andExpect(status().isOk());
        assertTrue(session.isInvalid());mvc.perform(get("/api/v1/galaxy/summary")).andExpect(status().isUnauthorized());
    }
}
