package com.company.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 旧请求所属 JVM 保持运行时，后台工作完成即可交接同一文件锁。 */
class SlotScheduleLeaseTest {
    @TempDir Path directory;

    @Test void switchesOnlyAfterAllOldTasksFinish() throws Exception {
        var active = directory.resolve("active");
        Files.writeString(active, "old");
        var old = new SlotRuntime.SlotScheduleLease(directory,"old");
        var next = new SlotRuntime.SlotScheduleLease(directory,"new");
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var calls = new AtomicInteger();
        try (var threads = Executors.newSingleThreadExecutor()) {
            var running = threads.submit(() -> old.runIfActive(() -> {
                started.countDown();
                try { assertTrue(finish.await(10, TimeUnit.SECONDS)); }
                catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
            }));
            try {
                assertTrue(started.await(10, TimeUnit.SECONDS));
                old.runIfActive(calls::incrementAndGet);
                Files.writeString(active,"new");
                old.runIfActive(calls::incrementAndGet);
                try(var probe=FileChannel.open(directory.resolve("scheduler.lock"),StandardOpenOption.WRITE)){
                    // 同一 JVM 的另一个通道与旧任务持有的系统文件锁冲突。
                    assertThrows(OverlappingFileLockException.class,probe::tryLock);
                }
            } finally { finish.countDown(); }
            running.get(10,TimeUnit.SECONDS);
        }
        next.runIfActive(calls::incrementAndGet);
        assertEquals(2,calls.get());
        assertThrows(IllegalStateException.class,() -> next.runIfActive(() -> { throw new IllegalStateException(); }));
        next.runIfActive(calls::incrementAndGet);
        assertEquals(3,calls.get());
    }
}
