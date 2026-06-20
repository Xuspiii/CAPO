package com.capo.loop

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled

/** Cron-driven rebalance cycle, active only when `capo.scheduled.enabled=true`. */
@Configuration
@ConditionalOnProperty(name = ["capo.scheduled.enabled"], havingValue = "true")
@EnableScheduling
class ScheduledCycleTrigger(private val cycleService: CycleService) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = "\${capo.scheduled.cron}")
    fun tick() {
        log.info("Scheduled trigger: running rebalance cycle…")
        cycleService.runOneCycle()
    }
}
