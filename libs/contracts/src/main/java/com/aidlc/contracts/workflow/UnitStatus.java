package com.aidlc.contracts.workflow;

import static com.aidlc.contracts.support.Checks.notBlank;
import static com.aidlc.contracts.support.Checks.notNull;
import static com.aidlc.contracts.support.Checks.orEmpty;

import java.util.List;

/**
 * Trạng thái một unit ở Construction.
 *
 * @param unitId       id unit (từ unit-of-work-dependency.json)
 * @param stage        vị trí trong pipeline
 * @param currentStep  bước đang chạy (ví dụ {@code 3.5a}) hoặc null
 * @param lockVersion  phiên bản khóa hiện tại (0 = chưa khóa)
 * @param dependsOn    unit phải xong trước
 */
public record UnitStatus(
        String unitId,
        UnitStage stage,
        String currentStep,
        int lockVersion,
        List<String> dependsOn) {

    public UnitStatus {
        notBlank(unitId, "unitId");
        notNull(stage, "stage");
        dependsOn = orEmpty(dependsOn);
    }
}
