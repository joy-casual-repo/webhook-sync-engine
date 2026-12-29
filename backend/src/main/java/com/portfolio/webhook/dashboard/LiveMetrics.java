package com.portfolio.webhook.dashboard;

import java.util.List;

/**
 * @param current how many deliveries are in each unfinished state right now
 * @param series  activity per time bucket, oldest first, with empty buckets included
 */
public record LiveMetrics(int bucketSeconds, Current current, List<Bucket> series) {

    public record Current(long pending, long inProgress, long retrying, long deadLettered) {}

    /** Counts deliveries, not events: an event with three subscribers counts as three. */
    public record Bucket(long epochSecond, long ingested, long delivered, long retried, long deadLettered) {}
}
