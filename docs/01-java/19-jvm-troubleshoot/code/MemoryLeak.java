/**
 * 场景 2：内存泄漏怎么找
 *
 * 典型的「只加不减」的本地缓存 —— 线上最常见的内存泄漏形态。
 *
 * 运行：java -Xmx512m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp/leak.hprof MemoryLeak.java
 *
 * 核心判定（面试必答）：
 *   强制 Full GC 后 used 能回落 → 只是「占得多」，不是泄漏
 *   强制 Full GC 后 used 不回落、且持续单调上升 → 泄漏（对象可达，GC 收不掉）
 */
import java.util.HashMap;
import java.util.Map;

public class MemoryLeak {

    // ★ 罪魁祸首：静态 Map 当缓存，put 了从不 remove
    static final Map<Long, byte[]> CACHE = new HashMap<>();

    static long usedMB() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / 1024 / 1024;
    }

    public static void main(String[] args) throws Exception {
        long pid = ProcessHandle.current().pid();
        System.out.println("PID = " + pid);
        System.out.println("另开窗口观察：");
        System.out.println("  jcmd " + pid + " GC.class_histogram | head -8     # 谁占最多");
        System.out.println("  jstat -gcutil " + pid + " 1000 5                 # 看 O 列单调上升");
        System.out.println("─".repeat(72));

        for (long i = 1; ; i++) {
            // 1KB 一条，模拟「用户会话缓存」「本地字典缓存」
            CACHE.put(i, new byte[1024]);

            if (i % 20000 == 0) {
                long before = usedMB();
                // ① 每 4 万条强制一次 Full GC，看能不能回落
                if (i % 40000 == 0) {
                    System.gc();                       // G1 下 = Full GC
                    Thread.sleep(300);                 // 等 GC 收尾
                    long after = usedMB();
                    System.out.printf("entry=%-8d used=%4dMB → GC后=%4dMB  收回 %dMB %s%n",
                            i, before, after, before - after,
                            (before - after) < 5 ? "  ★ 收不掉 → 泄漏特征" : "");
                } else {
                    System.out.printf("entry=%-8d used=%4dMB  CACHE.size=%d%n",
                            i, before, CACHE.size());
                }
                Thread.sleep(600);
            }
        }
    }
}
