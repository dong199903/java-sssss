import java.util.concurrent.locks.AbstractQueuedSynchronizer;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;

/**
 * 实验 3：AQS 到底解决了什么
 *
 * 面试问「AQS 是什么」，标准回答是 CLH 双向队列 + state 变量。
 * 但真正要理解的是：AQS 把「排队 + 阻塞 + 唤醒」这套脏活全包了，
 * 你写一个锁只需要实现两个方法：tryAcquire / tryRelease。
 *
 * 本实验：手写一个互斥锁（不可重入），5 个线程抢锁，
 * 观察 AQS 的同步队列如何 FIFO 排队。
 *
 * 运行：java AqsMutexDemo.java
 */
public class AqsMutexDemo {

    /** ============ 全部锁逻辑就这一个类 ============ */
    static class Mutex implements Lock {
        static class Sync extends AbstractQueuedSynchronizer {
            // 我占着锁吗（用于打印）
            @Override
            protected boolean isHeldExclusively() {
                return getState() == 1;
            }

            /** ★ 子类只写「怎么算抢到」：CAS 把 state 从 0 改成 1 */
            @Override
            protected boolean tryAcquire(int acquires) {
                if (compareAndSetState(0, 1)) {
                    setExclusiveOwnerThread(Thread.currentThread());
                    return true;
                }
                return false; // 返回 false 后，AQS 自动把这个线程入队+阻塞，不用你管
            }

            /** ★ 子类只写「怎么算释放」：state 改回 0 */
            @Override
            protected boolean tryRelease(int releases) {
                if (getState() == 0) {
                    throw new IllegalMonitorStateException();
                }
                setExclusiveOwnerThread(null);
                setState(0); // 直接写，不用 CAS（只有持锁线程能走到这）
                return true; // 返回 true 后，AQS 自动唤醒队头线程，不用你管
            }
        }

        private final Sync sync = new Sync();

        @Override
        public void lock() {
            sync.acquire(1);     // acquire = tryAcquire 失败 → 入队 → park 阻塞
        }

        @Override
        public void unlock() {
            sync.release(1);     // release = tryRelease 成功 → unpark 队头
        }

        @Override
        public void lockInterruptibly() throws InterruptedException {
            sync.acquireInterruptibly(1);
        }

        @Override
        public boolean tryLock() {
            return sync.tryAcquire(1);
        }

        @Override
        public boolean tryLock(long time, java.util.concurrent.TimeUnit unit)
                throws InterruptedException {
            return sync.tryAcquireNanos(1, unit.toNanos(time));
        }

        @Override
        public Condition newCondition() {
            return sync.new ConditionObject();
        }

        int queueLength() {
            return sync.getQueueLength();
        }
    }

    public static void main(String[] args) {
        Mutex lock = new Mutex();
        System.out.println("手写 Mutex：只实现了 tryAcquire / tryRelease 两个方法（各约 5 行）");
        System.out.println("排队 / 阻塞 / 唤醒 全部由 AbstractQueuedSynchronizer 提供");
        System.out.println();
        System.out.println("════ 5 个线程抢同一把锁，看 AQS 队列变化 ════");

        for (int i = 1; i <= 5; i++) {
            final int id = i;
            Thread t = new Thread(() -> {
                sleep(id == 1 ? 100 : 20); // 让 t1 先启动，制造「1 个持锁 + 4 个排队」的局面
                lock.lock();
                try {
                    System.out.printf("  %s 拿到锁（拿锁顺序 = FIFO）  AQS队列剩余=%d%n",
                            Thread.currentThread().getName(), lock.queueLength());
                    sleep(300);
                } finally {
                    lock.unlock();
                }
            }, "t" + i);
            t.start();
        }

        sleep(150);
        System.out.printf("  [观察] 此刻 1 人持锁，AQS 同步队列长度 = %d（4 个线程在队列里 park）%n",
                lock.queueLength());
        System.out.println("  [观察] 这 4 个线程不消耗 CPU —— 状态是 WAITING (parking)，不是自旋");

        sleep(2500);
        System.out.println();
        System.out.println("════ 对照：如果不用 AQS，你要自己写什么 ════");
        System.out.println("  1. 抢不到锁的线程挂到哪里？（等待队列 + LockSupport.park）");
        System.out.println("  2. 释放锁时唤醒谁？（队头 unpark，还得防竞态：刚唤醒又被别人插队）");
        System.out.println("  3. 线程被中断了怎么出队？（否则队列泄漏）");
        System.out.println("  → 这些全是 AQS 的 acquire/release 模板方法里写好的");
        System.out.println();
        System.out.println("════ 常见 AQS 家族成员（面试列举）════");
        System.out.println("  ReentrantLock      state=重入次数（可重入：持有者再 CAS 可通过）");
        System.out.println("  Semaphore          state=剩余许可数（多线程同时过）");
        System.out.println("  CountDownLatch     state=倒计数，到 0 全放行");
        System.out.println("  ReentrantReadWriteLock state 拆高低 16 位：读计数 / 写计数");
        System.out.println("  —— 它们全都是「只写 tryAcquire/tryRelease」的差异，其余复用 AQS");
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
