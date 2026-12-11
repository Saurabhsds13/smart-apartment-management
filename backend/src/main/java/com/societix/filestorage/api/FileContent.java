package com.societix.filestorage.api;

/** A file's metadata together with its bytes, returned by a verified download. */
public record FileContent(FileView file, byte[] bytes) {
}
