package com.st.deckpilot.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** At start-up, creates the admin account (first ADMIN_EMAILS entry) with the password from ADMIN_PASSWORD. */
@Component
public class AdminSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminSeeder.class);

    private final AuthService auth;
    private final String password;

    public AdminSeeder(AuthService auth, @Value("${deckpilot.auth.admin-password:}") String password) {
        this.auth = auth;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            String msg = auth.seedAdmin(password);
            if (msg != null) {
                log.info(msg);
            }
        } catch (AuthException e) {
            log.error("ADMIN_PASSWORD was not used: {}", e.getMessage());
        }
    }
}
