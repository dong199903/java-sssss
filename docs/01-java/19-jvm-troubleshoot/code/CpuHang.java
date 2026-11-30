/**
 * 场景 1：CPU 飙到 100% 怎么定位
 *
 * 起 4 个线程：1 个死循环空转（罪魁）、3 个正常陪跑。
 * 任务：不给提示，用 top / ps -M / jstack 找出是哪个线程、哪一行代码。
 *
 * 运行：java CpuHang.java
 */
public class CpuHang {

    static volatile boolean running = true;

    public static void main(String[] args) throws Exception {
        long pid = ProcessHandle.current().pid();
        System.out.println("PID = " + pid);
        System.out.println("─".repeat(70));
        System.out.println("抓现场三条命令：");
        System.out.println("  ① ps -M " + pid + " | sort -k4 -nr | head -6      # 哪个线程吃 CPU");
        System.out.println("  ② jcmd " + pid + " Thread.print > /tmp/td.txt    # 线程快照");
        System.out.println("  ③ 把①里线程的十进制 tid 转 16 进制，去②的 nid 里搜");
        System.out.println("─".repeat(70));

        // 线程 A：正常业务，大部分时间在等 IO
        new Thread(() -> {
            while (running) {
                sleep(500);
            }
        }, "normal-worker").start();

        // 线程 B：正常业务
        new Thread(() -> {
            while (running) {
                sleep(1000);
            }
        }, "biz-worker-2").start();

        // 线程 C：★ 罪魁祸首 —— 死循环空转，一秒钟也不让出 CPU
        new Thread(() -> {
            long x = 0;
            while (running) {
                x++;              // ← 就是这一行，jstack 会精确指到这里
            }
        }, "hot-loop").start();

        // 线程 D：陪跑
        new Thread(() -> {
            while (running) {
                sleep(2000);
            }
        }, "main-worker").start();

        System.out.println("已启动，保持 120 秒，请在此期间抓现场\n");
        sleep(120_000);
        running = false;
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
