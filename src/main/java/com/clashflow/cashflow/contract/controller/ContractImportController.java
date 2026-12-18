package com.clashflow.cashflow.contract.controller;

import com.clashflow.cashflow.common.ApiResponse;
import com.clashflow.cashflow.contract.service.ContractImportService;
import com.clashflow.cashflow.contract.service.ContractOcrTaskService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/contracts")
class ContractImportController {

    private final ContractImportService imports;
    private final ContractOcrTaskService ocrTasks;

    ContractImportController(ContractImportService imports, ContractOcrTaskService ocrTasks) {
        this.imports = imports;
        this.ocrTasks = ocrTasks;
    }

    @PostMapping("/import/confirm")
    ApiResponse<?> confirmImport(@RequestBody Map<String, Object> payload) {
        return new ApiResponse<>(0, "合同已入库", imports.confirmImport(payload));
    }

    @PostMapping("/{contractId}/parse")
    ApiResponse<?> parseExisting(@PathVariable int contractId) {
        return new ApiResponse<>(0, "解析完成", imports.parseExisting(contractId));
    }

    @PostMapping("/ocr/recognize")
    ApiResponse<?> recognize(@RequestParam("file") MultipartFile file,
                            @RequestParam(name = "file_category", defaultValue = "合同") String fileCategory,
                            @RequestParam(name = "mode", defaultValue = "pdfplumber") String mode,
                            @RequestParam(name = "max_pages", required = false) Integer maxPages) throws IOException {
        if (file == null || file.isEmpty()) {
            return ApiResponse.error(400, "上传文件为空");
        }
        return new ApiResponse<>(0, "解析成功", ocrTasks.recognize(
                file.getOriginalFilename(), file.getBytes(), fileCategory, mode, maxPages));
    }

    @PostMapping("/ocr/tasks")
    ApiResponse<?> createOcrTask(@RequestParam("file") MultipartFile file,
                                 @RequestParam(name = "file_category", defaultValue = "合同") String fileCategory,
                                 @RequestParam(name = "mode", defaultValue = "pdfplumber") String mode,
                                 @RequestParam(name = "max_pages", required = false) Integer maxPages) throws IOException {
        if (file == null || file.isEmpty()) {
            return ApiResponse.error(400, "上传文件为空");
        }
        Map<String, Object> task = ocrTasks.create(
                file.getOriginalFilename(), file.getBytes(), fileCategory, mode, maxPages);
        return new ApiResponse<>(0, "解析任务已提交", task);
    }

    @GetMapping("/ocr/tasks/{taskId}")
    ApiResponse<?> getOcrTask(@PathVariable String taskId) {
        return ApiResponse.ok(ocrTasks.get(taskId));
    }

    @PostMapping("/ocr/tasks/{taskId}/cancel")
    ApiResponse<?> cancelOcrTask(@PathVariable String taskId) {
        return new ApiResponse<>(0, "任务已取消", ocrTasks.cancel(taskId));
    }
}
