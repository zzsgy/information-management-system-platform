package com.company.platform;

import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.TaskManagementConfigUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** 部署槽共用后台任务执行权，普通单实例沿用 Spring 的调度器。 */
@Configuration(proxyBeanMethods = false)
class SlotRuntime {
    @Bean(name = TaskManagementConfigUtils.SCHEDULED_ANNOTATION_PROCESSOR_BEAN_NAME)
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static ScheduledAnnotationBeanPostProcessor scheduling() {
        String directory = System.getenv("IMS_SLOT_DIRECTORY");
        if (directory == null) return new ScheduledAnnotationBeanPostProcessor();
        return new SlotSchedules(Path.of(directory), System.getenv("IMS_SLOT_REVISION"));
    }

    /** 锁随 JVM 退出释放，让旧版正在执行的通知、备份等工作先结束。 */
    private static final class SlotSchedules extends ScheduledAnnotationBeanPostProcessor {
        private final Path directory;
        private final String revision;
        private FileChannel channel;
        private FileLock lease;

        SlotSchedules(Path directory, String revision) {
            this.directory = directory;
            this.revision = revision;
        }

        @Override
        protected Runnable createRunnable(Object target, Method method, String qualifier) {
            Runnable task = super.createRunnable(target, method, qualifier);
            return () -> {
                if (ownsSchedule()) task.run();
            };
        }

        private synchronized boolean ownsSchedule() {
            try {
                if (!revision.equals(Files.readString(directory.resolve("active")).trim())) return false;
                if (lease == null) {
                    if (channel == null) {
                        channel = FileChannel.open(directory.resolve("scheduler.lock"),
                                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                    }
                    lease = channel.tryLock();
                }
                return lease != null;
            } catch (NoSuchFileException e) {
                return false;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** 请求排空或父进程退出后，管道关闭，触发 Spring 的正常停机流程。 */
    @Bean
    @ConditionalOnProperty("ims.slot.revision")
    ApplicationRunner watchSupervisor(ConfigurableApplicationContext context) {
        return args -> Thread.ofPlatform().daemon().name("ims-slot-supervisor").start(() -> {
            try {
                while (System.in.read() != -1) { /* 管道保持打开即表示入口仍在使用本实例。 */ }
            } catch (IOException ignored) {
                // 父进程异常结束也应关闭本槽。
            }
            context.close();
        });
    }
}

/** 槽内匿名只读探针，供入口核对版本、启动引导及数据库连接。 */
@RestController
@ConditionalOnProperty("ims.slot.revision")
class SlotReadiness {
    private final ApplicationAvailability availability;
    private final Sql db;

    SlotReadiness(ApplicationAvailability availability, Sql db) {
        this.availability = availability;
        this.db = db;
    }

    @GetMapping("/_ims/ready")
    String ready() {
        if (availability.getReadinessState() != ReadinessState.ACCEPTING_TRAFFIC
                || db.count("SELECT count(*) FROM platform_meta.instance") != 1) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        return System.getenv("IMS_SLOT_REVISION");
    }
}
