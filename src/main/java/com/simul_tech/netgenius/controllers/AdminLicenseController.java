package com.simul_tech.netgenius.controllers;

import com.simul_tech.netgenius.dto.common.ApiError;
import com.simul_tech.netgenius.dto.license.AdminLicenseResponse;
import com.simul_tech.netgenius.dto.license.CreateLicenseBatchRequest;
import com.simul_tech.netgenius.dto.license.CreateLicenseRequest;
import com.simul_tech.netgenius.dto.license.CreatedLicenseResponse;
import com.simul_tech.netgenius.dto.license.LicenseBatchResponse;
import com.simul_tech.netgenius.dto.license.LicenseBatchSummary;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Администрирование лицензий: выпуск одиночных ключей и партий, просмотр всех лицензий. */
@RestController
@RequestMapping(value = "/admin/licenses", produces = "application/json")
@RequiredArgsConstructor
@Tag(name = "Admin Licenses", description = "Выпуск и управление лицензиями (только ADMIN)")
@SecurityRequirement(name = "bearerAuth")
public class AdminLicenseController {
    private final LicenseService licenseService;
    private final LicenseAllocationService allocation;

    @PostMapping("/create")
    @Operation(summary = "Создать одиночную лицензию",
            description = "Если указан universityId, лицензия входит в новую партию из одного места.")
    @ApiResponse(responseCode = "201", description = "Лицензия создана")
    public ResponseEntity<CreatedLicenseResponse> create(
            @Valid @RequestBody(required = false) CreateLicenseRequest request) {
        CreateLicenseRequest body = request != null ? request : new CreateLicenseRequest(null);
        return ResponseEntity.status(HttpStatus.CREATED).body(licenseService.create(body));
    }

    @PostMapping("/batch")
    @Operation(summary = "Создать партию лицензий",
            description = "Для распределения преподавателям нужен universityId. Исходные коды дают обычную "
                    + "лицензию без группы и заменяются при назначении преподавателю.")
    @ApiResponse(responseCode = "201", description = "Партия лицензий создана")
    public ResponseEntity<LicenseBatchResponse> createBatch(
            @Valid @RequestBody CreateLicenseBatchRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(licenseService.createBatch(request));
    }

    @GetMapping
    @Operation(summary = "Все лицензии")
    public ResponseEntity<List<AdminLicenseResponse>> findAll() {
        return ResponseEntity.ok(licenseService.findAll());
    }

    @GetMapping("/batches")
    @Operation(summary = "Партии и количество мест в каждом состоянии")
    public List<LicenseBatchSummary> batches() {
        return allocation.batches();
    }

    @GetMapping("/teachers")
    @Operation(summary = "Подтверждённые преподаватели, которым можно выделить лицензии")
    public List<EligibleTeacher> teachers() {
        return allocation.eligibleTeachers();
    }

    @PostMapping("/batches/{id}/assign")
    @Operation(summary = "Выделить места преподавателю и отправить уведомление",
            description = "Коды выделенных мест заменяются. При нехватке свободных мест операция отменяется целиком.")
    @ApiResponse(responseCode = "200", description = "Назначенные места без кодов", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "Недостаточно мест, у партии нет вуза или преподаватель не подтверждён",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public List<TeacherLicense> assign(@PathVariable Long id, @Valid @RequestBody AssignRequest request) {
        return allocation.assign(id, request);
    }

    @PostMapping("/{id}/reclaim")
    @Operation(summary = "Вернуть неиспользованное место преподавателя в партию с заменой кода")
    @ApiResponse(responseCode = "200", description = "Лицензия возвращена в партию", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "Место не назначено или уже использовано",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public AdminLicenseResponse reclaim(@PathVariable Long id) {
        return allocation.reclaim(id);
    }
}
