package com.eshopbox.ratelimiter.model;

@FunctionalInterface
public interface RateLimiter {

    boolean allowRequest();
}
