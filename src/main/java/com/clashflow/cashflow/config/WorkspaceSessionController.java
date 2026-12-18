package com.clashflow.cashflow.config;

import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class WorkspaceSessionController {
    @GetMapping("/session")
    public Map<String,Object> session(Authentication auth, CsrfToken csrf) {
        return Map.of("authenticated",auth!=null, "username",auth==null?"":auth.getName(),
            "csrf",csrf.getToken(), "header",csrf.getHeaderName());
    }
}
