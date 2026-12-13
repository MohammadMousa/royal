package com.royal.auth;

import java.lang.annotation.*;

/** Callable without signing in. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface PublicEndpoint {}
