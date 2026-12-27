package com.aidlc.backend.project.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * Đưa {@link JobStreamSignal} tới mọi instance backend đang giữ kết nối SSE (D-M9.2).
 * <ul>
 *   <li>{@code local} (mặc định): gọi thẳng {@link JobEventStream} của instance này.</li>
 *   <li>{@code redis}: pub/sub kênh {@value #CHANNEL}; mọi instance (kể cả instance gửi) nhận và gửi cho client
 *       của mình. Redis lỗi thì client vẫn nhận thay đổi qua poll (chậm hơn, tối đa {@code sse-poll-interval}).</li>
 * </ul>
 */
interface JobStreamFanout {

    String CHANNEL = "aidlc:sse:jobs";

    void publish(JobStreamSignal signal);

    @Configuration
    class Config {

        private static final Logger log = LoggerFactory.getLogger(JobStreamFanout.class);

        @Bean
        @ConditionalOnProperty(name = "aidlc.jobs.sse-fanout", havingValue = "local", matchIfMissing = true)
        JobStreamFanout localJobStreamFanout(ObjectProvider<JobEventStream> stream) {
            return signal -> stream.getObject().deliver(signal);
        }

        @Bean
        @ConditionalOnProperty(name = "aidlc.jobs.sse-fanout", havingValue = "redis")
        JobStreamFanout redisJobStreamFanout(StringRedisTemplate redis, ObjectMapper mapper) {
            return signal -> {
                try {
                    redis.convertAndSend(CHANNEL, mapper.writeValueAsString(signal));
                } catch (JsonProcessingException | RuntimeException e) {
                    log.warn("SSE fan-out via Redis failed for job {} (clients catch up by polling): {}",
                            signal.jobId(), e.toString());
                }
            };
        }

        @Bean
        @ConditionalOnProperty(name = "aidlc.jobs.sse-fanout", havingValue = "redis")
        RedisMessageListenerContainer jobStreamListener(RedisConnectionFactory connections, ObjectMapper mapper,
                ObjectProvider<JobEventStream> stream) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connections);
            container.addMessageListener((message, pattern) -> {
                try {
                    JobStreamSignal signal = mapper.readValue(new String(message.getBody(), StandardCharsets.UTF_8),
                            JobStreamSignal.class);
                    stream.getObject().deliver(signal);
                } catch (Exception e) {
                    log.warn("bad SSE fan-out message: {}", e.toString());
                }
            }, new ChannelTopic(CHANNEL));
            return container;
        }
    }
}
