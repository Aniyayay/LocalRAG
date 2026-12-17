package com.localrag.controller;

import com.localrag.service.DocumentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 文档管理对外接口（浏览器仅访问 Java）。
 *
 * <p>GET /api/documents            文档列表
 * <p>GET /api/documents/{id}       文档详情
 * <p>POST /api/documents           上传文档（multipart）
 * <p>DELETE /api/documents/{id}    删除文档</p>
 */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentService documentService;

    public DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    @PostMapping
    public ResponseEntity<DocumentService.UploadResult> upload(
            @RequestParam("file") MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED).body(documentService.upload(file));
    }

    @GetMapping
    public List<DocumentService.DocumentSummary> list() {
        return documentService.list();
    }

    @GetMapping("/{documentId}")
    public DocumentService.DocumentDetail detail(@PathVariable String documentId) {
        return documentService.detail(documentId);
    }

    @DeleteMapping("/{documentId}")
    public DocumentService.DeleteResult delete(@PathVariable String documentId) {
        return documentService.delete(documentId);
    }
}
