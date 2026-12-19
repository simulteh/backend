package com.simul_tech.netgenius.dto.license;

import java.time.Instant;

/** Взаимоисключающие счётчики на момент запроса. */
public record LicenseBatchSummary(Long batchId, Long universityId, int quantity, Instant createdAt,
                                  long free, long assigned, long distributed,
                                  long activated, long expired, long revoked) { }
