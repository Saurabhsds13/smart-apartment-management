package com.societix.filestorage.internal;

import java.io.IOException;
import java.net.URI;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.societix.common.api.ValidationException;
import com.societix.filestorage.api.FileContent;
import com.societix.filestorage.api.FileDownloadLink;
import com.societix.filestorage.api.FileService;
import com.societix.filestorage.api.FileView;

/**
 * REST endpoints for secure upload and brokered download (task 34.2; Req 1.11, 1.12, 17.6, 17.7).
 * No endpoint takes a society id; scope comes from the session. Downloads are always served as an
 * attachment with {@code nosniff}, so an uploaded file is never rendered or executed in the app origin.
 */
@RestController
@RequestMapping("/api/v1/files")
class FileController {

    private final FileService service;

    FileController(FileService service) {
        this.service = service;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<FileView> upload(@RequestParam("file") MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new ValidationException("file", "empty", "Choose a file to upload.");
        }
        FileView created = service.upload(file.getOriginalFilename(), file.getContentType(), file.getBytes());
        return ResponseEntity.created(URI.create("/api/v1/files/" + created.id())).body(created);
    }

    @GetMapping("/{id}")
    FileView get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/{id}/download-link")
    FileDownloadLink downloadLink(@PathVariable UUID id) {
        return service.createDownloadLink(id);
    }

    @GetMapping("/{id}/content")
    ResponseEntity<byte[]> content(@PathVariable UUID id,
                                   @RequestParam("expires") long expires,
                                   @RequestParam("sig") String sig) {
        FileContent c = service.download(id, expires, sig);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(c.file().contentType()))
                .contentLength(c.bytes().length)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(c.file().originalName(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .body(c.bytes());
    }
}
