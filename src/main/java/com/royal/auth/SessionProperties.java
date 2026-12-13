package com.royal.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("royal.session")
public record SessionProperties(Duration idleTimeout, Duration maxLifetime) {}
