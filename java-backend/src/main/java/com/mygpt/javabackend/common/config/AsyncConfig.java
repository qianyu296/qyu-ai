package com.mygpt.javabackend.common.config;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableAsync
public class AsyncConfig {

    /**
     * 注册应用级异步线程池，供 @Async 方法执行后台任务时复用。
     */
    @Bean("applicationTaskExecutor")
    public Executor applicationTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        // 常驻核心线程，优先覆盖日常轻量异步任务。
        executor.setCorePoolSize(8);
        // 峰值线程数，用于吸收短时并发增长。
        executor.setMaxPoolSize(16);
        // 排队容量，避免突发流量下过早拒绝任务。
        executor.setQueueCapacity(200);
        // 线程名前缀便于排查日志和线程栈。
        executor.setThreadNamePrefix("app-async-");
        // 优雅停机时等待任务完成，减少处理中任务直接中断。
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        // 队列和线程都满时，由提交任务的调用线程兜底执行，降低任务直接丢失风险。
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }
}
