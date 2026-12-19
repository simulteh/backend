package com.simul_tech.netgenius.controllers;

import com.simul_tech.netgenius.dto.common.ApiError;
import com.simul_tech.netgenius.dto.license.ActivatedLicenseResponse;
import com.simul_tech.netgenius.dto.license.LicenseAllocationDtos.*;
import com.simul_tech.netgenius.services.LicenseAllocationService;
import com.simul_tech.netgenius.services.LicenseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping(value = "/teacher/licenses", produces = "application/json")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Teacher Licenses", description = "Лицензии текущего преподавателя и выдача в свои группы")
public class TeacherLicenseController {
    private final LicenseAllocationService allocation;
    private final LicenseService licenses;

    @GetMapping
    @Operation(summary = "Мои места во всех партиях, полный ключ только для DISTRIBUTED")
    public List<TeacherLicense> inventory() {
        return allocation.inventory();
    }

    @PostMapping("/distribute")
    @Operation(summary = "Выдать одноразовые ключи для группы из своей части партии")
    @ApiResponse(responseCode = "200", description = "Ключи для передачи ученикам", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "Недостаточно мест или вуз группы не совпадает с вузом партии",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public List<TeacherLicense> distribute(@Valid @RequestBody DistributeRequest request) {
        return allocation.distribute(request);
    }

    @PostMapping("/direct")
    @Operation(summary = "Зачислить студента и сразу активировать одно место без передачи кода")
    @ApiResponse(responseCode = "200", description = "Лицензия активирована, студент состоит в группе", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "Нет свободного места, зачисление невозможно или лицензия уже действует",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public ActivatedLicenseResponse direct(@Valid @RequestBody DirectRequest request) {
        return licenses.direct(request);
    }

    @PostMapping("/{id}/recall")
    @Operation(summary = "Отозвать выданный неактивированный ключ и вернуть место преподавателю")
    @ApiResponse(responseCode = "200", description = "Место возвращено преподавателю", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "Можно отозвать только ключ в состоянии DISTRIBUTED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public TeacherLicense recall(@PathVariable Long id) {
        return allocation.recall(id);
    }

    @GetMapping(value = "/export", produces = "text/csv;charset=UTF-8")
    @Operation(summary = "Скачать неактивированные ключи своей группы в CSV")
    public ResponseEntity<String> export(@RequestParam Long groupId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"licenses-" + groupId + ".csv\"")
                .body(allocation.export(groupId));
    }
}
