import sun.misc.Unsafe;

import java.lang.reflect.Field;

/**
 * 实验 1：用对象头 Mark Word 直接观察锁升级
 *
 * 关键：synchronized 的锁状态就存在对象头的 Mark Word 里，低 3 位就是锁标志。
 *      001 = 无锁   101 = 偏向锁   00 = 轻量级锁   10 = 重量级锁
 *
 * 运行：
 *   java -XX:-UseCompressedOops LockUpgradeDemo.java
 *   （关掉指针压缩，对象头前 8 字节就是完整的 Mark Word）
 */
public class LockUpgradeDemo {

    static Unsafe U;

    static {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (Unsafe) f.get(null);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** 读对象头前 8 字节 = Mark Word */
    static long mark(Object o) {
        return U.getLong(o, 0L);
    }

    static String state(long m) {
        int bits = (int) (m & 0b111);
        return switch (bits) {
            case 0b001 -> "无锁 (001)";
            case 0b101 -> "偏向锁 (101)";
            case 0b000 -> "轻量级锁 (00)";
            case 0b010 -> "重量级锁 (10)";
            default -> "未知 (" + Integer.toBinaryString(bits) + ")";
        };
    }

    static String bits(long m) {
        String s = Integer.toBinaryString((int) (m & 0b111));
        return "000".substring(s.length()) + s;
    }

    static void show(String phase, Object o) {
        long m = mark(o);
        System.out.printf("  %-26s 低3位=%s  →  %s%n", phase, bits(m), state(m));
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("JDK 版本 = " + System.getProperty("java.version")
                + "（JDK 15+ 默认禁用偏向锁）");
        System.out.println();

        Object lock = new Object();

        System.out.println("════ 阶段 1：无锁 ════");
        show("刚创建", lock);
        System.out.println("  说明：没有线程持有，Mark Word 低 3 位是 001");
        System.out.println();

        System.out.println("════ 阶段 2：单线程 synchronized ════");
        synchronized (lock) {
            show("单线程持有锁中", lock);
            System.out.println("  说明：低 2 位变 00，Mark Word 指向线程栈上的 Lock Record");
            System.out.println("        —— 这就是【轻量级锁】，靠 CAS 抢，不惊动操作系统");
            System.out.println();
        }
        show("释放后", lock);
        System.out.println("  说明：恢复无锁");
        System.out.println();

        System.out.println("════ 阶段 3：两个线程竞争 ════");
        Thread t1 = new Thread(() -> {
            synchronized (lock) {
                show("t1 持锁中", lock);
                sleep(2500);
            }
        }, "t1");
        t1.start();
        sleep(300);

        Thread t2 = new Thread(() -> {
            synchronized (lock) {
                System.out.println("  t2 终于拿到锁了（它刚刚在排队）");
            }
        }, "t2");
        t2.start();
        sleep(500);

        System.out.println("  t2 线程状态 = " + t2.getState()
                + "   ← BLOCKED = 被操作系统挂起，不占 CPU");
        show("竞争激烈时", lock);
        System.out.println("  说明：低 2 位变 10 = 【重量级锁】，改用操作系统互斥量");
        System.out.println("        线程从自旋（占 CPU）变成挂起（不占 CPU，但上下文切换代价大）");

        t1.join();
        t2.join();

        System.out.println();
        System.out.println("════ 结论 ════");
        System.out.println("  同一个 synchronized，随竞争程度不同，底层换了三种实现：");
        System.out.println("  CAS 自旋 → 操作系统互斥量");
        System.out.println("  「锁升级」不是升级 API，是 JVM 自动换实现。");
    }
}
