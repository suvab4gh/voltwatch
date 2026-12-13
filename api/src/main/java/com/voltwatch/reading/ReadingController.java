package com.voltwatch.reading;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
@Validated
public class ReadingController {

    private final ReadingService readingService;

    public ReadingController(ReadingService readingService) {
        this.readingService = readingService;
    }

    @PostMapping("/readings")
    @ResponseStatus(HttpStatus.CREATED)
    public Reading ingest(@Valid @RequestBody ReadingRequest request) {
        return readingService.ingest(request);
    }

    @GetMapping("/devices/{id}/readings")
    public List<Reading> recent(@PathVariable Long id,
                                @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        return readingService.recent(id, limit);
    }
}
