package com.aidlc.backend.userorg.api;

import java.util.UUID;

/**
 * @param maxActiveJobs       số job chưa kết thúc tối đa cùng lúc
 * @param maxJobsPerMonth     số job được start tối đa mỗi tháng (UTC)
 * @param gpuMinutesPerMonth  chỗ cho usage metering; null = không giới hạn (chưa áp dụng)
 */
public record OrgQuotaView(UUID orgId, int maxActiveJobs, int maxJobsPerMonth, Integer gpuMinutesPerMonth) {
}
