package com.st.deckpilot.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.st.deckpilot.render.PreviewService;
import com.st.deckpilot.render.TemplateException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.util.List;
import java.util.Map;

@RestControllerAdvice
public class TemplateExceptionHandler {

    @ExceptionHandler(TemplateException.class)
    public ResponseEntity<Map<String, Object>> badTemplate(TemplateException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "invalid_template", "details", List.of(e.getMessage())));
    }

    @ExceptionHandler(PreviewService.PreviewException.class)
    public ResponseEntity<Map<String, Object>> previewFailed(PreviewService.PreviewException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", "preview_failed", "details", List.of(e.getMessage())));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> tooBig(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(Map.of("error", "file_too_large", "details", List.of("Template exceeds the 15MB limit")));
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MissingServletRequestPartException.class})
    public ResponseEntity<Map<String, Object>> missingField(Exception e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "missing_field", "details", List.of(e.getMessage())));
    }

    /** deck field sent as multipart text but not valid JSON */
    @ExceptionHandler(JsonProcessingException.class)
    public ResponseEntity<Map<String, Object>> badJson(JsonProcessingException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "invalid_json", "details", List.of("deck field is not valid JSON")));
    }
}
