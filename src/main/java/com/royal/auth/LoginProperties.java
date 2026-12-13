package com.royal.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("royal.login")
public record LoginProperties(int maxFailuresPerUser, int maxFailuresPerIp, Duration lockDuration) {}
