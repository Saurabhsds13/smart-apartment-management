package com.societix.onboarding.internal;

import java.io.IOException;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.societix.common.api.ValidationException;
import com.societix.onboarding.api.ImportBatchView;
import com.societix.onboarding.api.ImportKind;
import com.societix.onboarding.api.ImportLimits;
import com.societix.onboarding.api.ImportReport;
import com.societix.onboarding.api.ImportResult;
import com.societix.onboarding.api.OnboardingProgress;
import com.societix.onboarding.api.OnboardingService;

/**
 * REST endpoints for guided onboarding and CSV data import (task 39.2; Req 4.1, 13.1). Scope comes
 * from the session; authorization and validation live in the service. The size is checked before
 * the upload is read into memory.
 */
@RestController
@RequestMapping("/api/v1/onboarding")
class OnboardingController {

    private final OnboardingService service;

    OnboardingController(OnboardingService service) {
        this.service = service;
    }

    @GetMapping("/progress")
    OnboardingProgress progress() {
        return service.progress();
    }

    @GetMapping("/imports")
    List<ImportBatchView> history() {
        return service.history();
    }

    @PostMapping(path = "/imports/{kind}/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ImportReport preview(@PathVariable ImportKind kind, @RequestParam("file") MultipartFile file)
            throws IOException {
        return service.preview(kind, file.getOriginalFilename(), file.getContentType(), read(file));
    }

    @PostMapping(path = "/imports/{kind}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    ImportResult commit(@PathVariable ImportKind kind, @RequestParam("file") MultipartFile file)
            throws IOException {
        return service.commit(kind, file.getOriginalFilename(), file.getContentType(), read(file));
    }

    private static byte[] read(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new ValidationException("file", "empty", "Choose a CSV file to upload.");
        }
        if (file.getSize() > ImportLimits.MAX_BYTES) {
            throw new ValidationException("file", "too-large", "The file must be at most 1 MB.");
        }
        return file.getBytes();
    }
}