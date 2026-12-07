package local.douyindl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

public class QueueRunnerTest {
    private static final String A = "https://v.douyin.com/AAA/";
    private static final String B = "https://v.douyin.com/BBB/";
    private static final String C = "https://v.douyin.com/CCC/";

    @Test
    public void runsOneItemAtATimeAndKeepsGoingAfterAFailure() {
        DownloadQueue queue = new DownloadQueue();
        queue.enqueue(Arrays.asList(A, B, C));
        List<String> started = new ArrayList<>();
        AtomicInteger idle = new AtomicInteger();
        QueueRunner runner = new QueueRunner(queue, item -> {
            started.add(item.url);
            assertEquals(1, queue.count(DownloadQueue.State.RUNNING));
            if (item.url.contains("BBB")) throw new IllegalStateException("视频服务器未返回完整文件");
            return new QueueRunner.Result("content://downloads/" + item.id, 64, "1080 × 1920");
        }, new QueueRunner.Listener() {
            @Override public void onFinished(DownloadQueue.Item item, Exception error) {}
            @Override public void onIdle() { idle.incrementAndGet(); }
        });
        runner.run();
        assertEquals(Arrays.asList(A, B, C), started);
        assertEquals(DownloadQueue.State.DONE, queue.items().get(0).state);
        assertEquals(DownloadQueue.State.FAILED, queue.items().get(1).state);
        assertEquals("视频服务器未返回完整文件", queue.items().get(1).error);
        assertEquals(DownloadQueue.State.DONE, queue.items().get(2).state);
        assertEquals(1, idle.get());
    }

    @Test
    public void aFailedItemCanBeRetriedWithoutRepasting() {
        DownloadQueue queue = new DownloadQueue();
        queue.enqueue(Collections.singletonList(A));
        AtomicInteger attempts = new AtomicInteger();
        QueueRunner failing = new QueueRunner(queue, item -> {
            if (attempts.incrementAndGet() == 1) throw new IllegalStateException("网络中断");
            return new QueueRunner.Result("content://downloads/retry", 32, "720 × 1280");
        }, null);
        failing.run();
        String id = queue.items().get(0).id;
        assertEquals(DownloadQueue.State.FAILED, queue.items().get(0).state);
        assertTrue(queue.retry(id));
        assertEquals(DownloadQueue.State.PENDING, queue.items().get(0).state);
        failing.run();
        assertEquals(DownloadQueue.State.DONE, queue.items().get(0).state);
        assertEquals(2, attempts.get());
    }

    @Test
    public void cancelStopsTheRunningItemAndClearsTheRemainingQueue() throws Exception {
        DownloadQueue queue = new DownloadQueue();
        queue.enqueue(Arrays.asList(A, B, C));
        CountDownLatch started = new CountDownLatch(1);
        AtomicInteger idle = new AtomicInteger();
        QueueRunner runner = new QueueRunner(queue, item -> {
            started.countDown();
            Thread.sleep(5000);
            return new QueueRunner.Result("content://downloads/" + item.id, 1, null);
        }, new QueueRunner.Listener() {
            @Override public void onFinished(DownloadQueue.Item item, Exception error) {}
            @Override public void onIdle() { idle.incrementAndGet(); }
        });
        Thread thread = new Thread(runner::run);
        thread.start();
        assertTrue(started.await(2, TimeUnit.SECONDS));
        runner.cancel();
        thread.join(2000);
        assertFalse(thread.isAlive());
        assertEquals(0, queue.count(DownloadQueue.State.PENDING));
        assertEquals(0, queue.count(DownloadQueue.State.RUNNING));
        assertEquals(3, queue.count(DownloadQueue.State.CANCELED));
        assertEquals(1, idle.get());
    }
}
