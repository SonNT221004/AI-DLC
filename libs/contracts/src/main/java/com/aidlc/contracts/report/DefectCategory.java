package com.aidlc.contracts.report;

import java.util.Set;

/**
 * Loại lỗi trong báo cáo 3.6 và tuyến sửa mặc định (tài liệu BDD):
 * lỗi code/security → 3.5a; lỗi step/dữ liệu test → 3.5b; sai AC/hợp đồng → 3.1;
 * lỗi runner/DB → Dev + QA.
 */
public enum DefectCategory {
    CODE(Set.of(FixRoute.CODE)),
    SECURITY(Set.of(FixRoute.CODE)),
    TEST_STEP(Set.of(FixRoute.TESTS)),
    TEST_DATA(Set.of(FixRoute.TESTS)),
    ACCEPTANCE_CRITERIA(Set.of(FixRoute.DESIGN)),
    CONTRACT(Set.of(FixRoute.DESIGN)),
    RUNNER(Set.of(FixRoute.CODE, FixRoute.TESTS)),
    DATABASE(Set.of(FixRoute.CODE, FixRoute.TESTS));

    private final Set<FixRoute> routes;

    DefectCategory(Set<FixRoute> routes) {
        this.routes = routes;
    }

    public Set<FixRoute> routes() {
        return routes;
    }
}
