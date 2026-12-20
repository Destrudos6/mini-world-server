package site.zefx.test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * 只给自动测试服用的小插件：用控制台命令模拟 MCGUI 页面的按钮点击。
 *
 * <p>玩家在网页式菜单里点一下按钮，最终也是服务端调用 MiniWorld 的 WebGui.handle(player, action)，
 * 这里只是把「浏览器里点一下」换成命令，让机器人和测试脚本能验证点击后的真实逻辑
 * （买东西、设家、管理改数据、二次确认……），不用去校准地图画界面上的像素坐标。
 *
 * <p>只在测试服安装（由 tests/harness 复制），绝不进 plugins.txt、不上正式服。
 */
public final class UITest extends JavaPlugin {

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase("uitest")) return false;
        if (args.length < 2 || !args[0].equalsIgnoreCase("click")) {
            sender.sendMessage("用法：/uitest click <玩家> <动作>");
            return true;
        }
        Player p = Bukkit.getPlayerExact(args[1]);
        if (p == null) {
            sender.sendMessage("玩家不在线：" + args[1]);
            return true;
        }
        StringBuilder act = new StringBuilder();
        for (int i = 2; i < args.length; i++) {
            if (i > 2) act.append(' ');
            act.append(args[i]);
        }
        try {
            Object jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
            if (jh == null) {
                sender.sendMessage("MiniWorld 插件没装");
                return true;
            }
            Field f = jh.getClass().getDeclaredField("webGui");
            f.setAccessible(true);
            Object webGui = f.get(jh);
            if (webGui == null) {
                sender.sendMessage("WebGui 还没建好（等服务器起完再试）");
                return true;
            }
            Method handle = webGui.getClass().getDeclaredMethod("handle", Player.class, String.class);
            handle.setAccessible(true);
            handle.invoke(webGui, p, act.toString());
            sender.sendMessage("已模拟点击 " + p.getName() + " → " + act);
        } catch (Exception e) {
            sender.sendMessage("模拟点击失败：" + e);
            getLogger().warning("模拟点击失败：" + e);
        }
        return true;
    }
}
