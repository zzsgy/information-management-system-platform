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

    /** 每次调度独立参与交接，HTTP 下载的排空与任务执行权分开。 */
    private static final class SlotSchedules extends ScheduledAnnotationBeanPostProcessor {
        private final SlotScheduleLease lease;

        SlotSchedules(Path directory, String revision) {
            this.lease = new SlotScheduleLease(directory, revision);
        }

        @Override
        protected Runnable createRunnable(Object target, Method method, String qualifier) {
            Runnable task = super.createRunnable(target, method, qualifier);
            return () -> lease.runIfActive(task);
        }
    }

    /** 同槽的调度线程共享一把跨进程锁，最后一个执行中的任务完成后就让出。 */
    static final class SlotScheduleLease {
        private final Path directory;
        private final String revision;
        private FileChannel channel;
        private int running;

        SlotScheduleLease(Path directory, String revision) {
            this.directory = directory;
            this.revision = revision;
        }

        void runIfActive(Runnable task) {
            if (!enter()) return;
            try {
                task.run();
            } finally {
                synchronized (this) {
                    if (--running == 0) release();
                }
            }
        }

        private synchronized boolean enter() {
            try {
                if (running == 0) {
                    channel = FileChannel.open(directory.resolve("scheduler.lock"),
                            StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                    if (channel.tryLock() == null) return false;
                }
                // 在持锁后读取当前槽，切换前开始的工作可结束，旧槽之后的轮询立即跳过。
                if (!revision.equals(Files.readString(directory.resolve("active")).trim())) return false;
                running++;
                return true;
            } catch (NoSuchFileException e) {
                return false;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                if (running == 0) release();
            }
        }

        private void release() {
            if (channel == null) return;
            try {
                channel.close(); // 关闭通道同步释放文件锁，进程异常退出同样由系统释放。
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                channel = null;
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
    private final SecurityLedger ledger;

    SlotReadiness(ApplicationAvailability availability, Sql db, SecurityLedger ledger) {
        this.availability = availability;
        this.db = db;
        this.ledger = ledger;
    }

    @GetMapping("/_ims/ready")
    String ready(jakarta.servlet.http.HttpServletResponse response) {
        var instances = db.rows("SELECT id,catalog_epoch FROM platform_meta.instance LIMIT 2");
        if (availability.getReadinessState() != ReadinessState.ACCEPTING_TRAFFIC || instances.size()!=1) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        var instance=instances.getFirst();
        int databaseEpoch=((Number)instance.get("catalog_epoch")).intValue();
        if ("true".equalsIgnoreCase(System.getenv("IMS_PLATFORM_ISOLATED_RESTORE"))) {
            int ledgerEpoch=ledger.catalogEpoch();
            if(databaseEpoch!=ledgerEpoch)throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            response.setIntHeader("X-IMS-Catalog-Database-Epoch",databaseEpoch);
            response.setIntHeader("X-IMS-Catalog-Ledger-Epoch",ledgerEpoch);
        } else {
            ledger.check((java.util.UUID)instance.get("id"),databaseEpoch);
        }
        return System.getenv("IMS_SLOT_REVISION");
    }
}
