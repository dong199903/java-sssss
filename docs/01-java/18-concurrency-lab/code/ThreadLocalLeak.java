/**
 * 交界实验 2：线程池 + ThreadLocal = 内存泄漏
 *
 * 为什么是「线程池」才有这个坑：
 *   ThreadLocalMap 挂在 Thread 对象上，生命周期 = 线程生命周期。
 *   new Thread() 用完线程就死，map 跟着走；
 *   线程池的 worker 线程【永不销毁】→ map 永不释放 → value 一直挂着。
 *
 * 运行：java -Xmx256m ThreadLocalLeak.java
 */
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class ThreadLocalLeak {

    static int SEQ = 1;

    static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(
            4, 4, 60, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(),
            r -> new Thread(r, "biz-worker-" + SEQ++));

    static long usedMB() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / 1024 / 1024;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("线程池固定 4 个线程（永不销毁），每个任务在 ThreadLocal 里存 8MB");
        System.out.println("─".repeat(72));

        // ── 对照组：普通局部变量，任务结束即释放
        for (int i = 0; i < 4; i++) {
            POOL.execute(() -> {
                byte[] temp = new byte[8 * 1024 * 1024];  // 只是局部变量
                temp[0] = 1;
            });
        }
        Thread.sleep(1500);
        System.gc();
        Thread.sleep(500);
        long afterNormal = usedMB();
        System.out.printf("对照组（局部变量，跑完 4×8MB）：GC 后 used = %dMB%n", afterNormal);
        System.out.println("  → 局部变量随任务结束变成垃圾，GC 正常回收");
        System.out.println();

        // ── 实验组：ThreadLocal 存，不 remove
        for (int i = 0; i < 4; i++) {
            POOL.execute(() -> {
                TL.set(new byte[8 * 1024 * 1024]);   // ★ 塞进 ThreadLocal，不 remove
            });
        }
        Thread.sleep(1500);
        System.gc();
        Thread.sleep(500);
        long afterTl = usedMB();
        System.out.printf("实验组（ThreadLocal 存 8MB，不 remove）：GC 后 used = %dMB%n", afterTl);
        System.out.printf("  → 涨了 %dMB，且 Full GC 收不掉%n", afterTl - afterNormal);
        System.out.println();

        System.out.println("════ 现在把线程池关掉，再看一次 ════");
        POOL.shutdown();
        POOL.awaitTermination(5, TimeUnit.SECONDS);   // 等 worker 线程真正退出
        Thread.sleep(500);
        System.gc();
        Thread.sleep(500);
        long afterShutdown = usedMB();
        System.out.printf("线程池关闭后：GC 后 used = %dMB（掉了 %dMB）%n",
                afterShutdown, afterTl - afterShutdown);
        System.out.println();
        System.out.println("★ 结论：ThreadLocal 的 value 生命周期 = 【线程】的生命周期，不是任务的生命周期");
        System.out.println("  线程池线程永不销毁 → value 永不释放 → 只有 finally { tl.remove(); } 能救");
    }

    // ★ 罪魁：静态 ThreadLocal，但是否泄漏的关键不在它是不是静态，
    //        而在于「用完有没有 remove」+「线程是不是池化的」
    static final ThreadLocal<byte[]> TL = new ThreadLocal<>();
}
