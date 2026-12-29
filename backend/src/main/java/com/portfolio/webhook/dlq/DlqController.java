package com.portfolio.webhook.dlq;

import com.portfolio.webhook.dashboard.DashboardRepository;
import com.portfolio.webhook.dashboard.DeliverySummary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/dlq")
class DlqController {

    private static final int MAX_BATCH = 1000;

    record DlqPage(long total, List<DeliverySummary> items) {}

    /** @param ids rows to replay; omit the body or the field to replay the oldest rows */
    record BatchReplayRequest(@Size(min = 1, max = MAX_BATCH) List<@NotNull Long> ids) {}

    /** @param remaining rows still in the DLQ; greater than zero means another call may be needed */
    record ReplayResult(int replayed, long remaining) {}

    private final DlqRepository dlq;
    private final DashboardRepository dashboard;

    DlqController(DlqRepository dlq, DashboardRepository dashboard) {
        this.dlq = dlq;
        this.dashboard = dashboard;
    }

    @GetMapping
    DlqPage list(@RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return new DlqPage(dlq.count(), dashboard.deadLetters(limit));
    }

    @PostMapping("/{id}/replay")
    @ResponseStatus(HttpStatus.ACCEPTED)
    ReplayResult replay(@PathVariable long id) {
        int replayed = dlq.replay(List.of(id));
        if (replayed == 0) {
            throw dlq.exists(id)
                    ? new ResponseStatusException(HttpStatus.CONFLICT, "Delivery is not in the dead-letter queue")
                    : new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown delivery");
        }
        return new ReplayResult(replayed, dlq.count());
    }

    @PostMapping("/replay-batch")
    @ResponseStatus(HttpStatus.ACCEPTED)
    ReplayResult replayBatch(@Valid @RequestBody(required = false) BatchReplayRequest request) {
        int replayed = request == null || request.ids() == null
                ? dlq.replayOldest(MAX_BATCH)
                : dlq.replay(request.ids());
        return new ReplayResult(replayed, dlq.count());
    }
}
