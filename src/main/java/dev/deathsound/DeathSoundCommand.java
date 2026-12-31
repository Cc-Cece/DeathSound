package dev.deathsound;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Admin command handler for {@code /ds reload} and {@code /ds test [player]}.
 */
public final class DeathSoundCommand implements CommandExecutor, TabCompleter {

    private static final String ADMIN_PERMISSION = "deathsound.admin";

    private final DeathSoundPlugin plugin;
    private final DeathSoundListener listener;

    public DeathSoundCommand(DeathSoundPlugin plugin, DeathSoundListener listener) {
        this.plugin = plugin;
        this.listener = listener;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            sender.sendMessage(Component.text("你没有权限执行此命令。", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            sendUsage(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> handleReload(sender);
            case "test" -> handleTest(sender, label, args);
            default -> sendUsage(sender, label);
        }
        return true;
    }

    private void handleReload(CommandSender sender) {
        plugin.reloadPluginConfig();
        DeathSoundConfig cfg = plugin.pluginConfig();
        String fallbackLabel = cfg.fallbackSound() != null ? cfg.fallbackSoundLabel() : "无（关闭）";
        String rpLabel = cfg.hasResourcePackUrl()
                ? (cfg.resourcePackRequired() ? "已配置（强制）" : "已配置（可选）")
                : "未配置（不下发）";

        String replayLabel = cfg.stopOnRespawn()
                ? "关闭(stop-on-respawn)"
                : (cfg.victimReplayOnRespawn()
                        ? "开启(延迟" + cfg.victimReplayDelayTicks() + "t/时长" + cfg.victimSoundDurationSeconds() + "s)"
                        : "关闭");

        sender.sendMessage(Component.text(
                "DeathSound 配置已重新加载："
                        + " 启用=" + (cfg.enabled() ? "是" : "否")
                        + "，默认音效=" + cfg.defaultSound()
                        + "，触发概率=" + cfg.chance()
                        + "，随机池=" + cfg.pool().size() + "首"
                        + "，兜底=" + fallbackLabel
                        + "，半径=" + cfg.radius()
                        + "，冷却=" + cfg.cooldownSeconds() + "s"
                        + "，复活重播=" + replayLabel
                        + "，规则数=" + cfg.rules().size()
                        + "，资源包=" + rpLabel,
                NamedTextColor.GREEN
        ));
    }

    private void handleTest(CommandSender sender, String label, String[] args) {
        Player target;
        if (args.length >= 2) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                target = Bukkit.getPlayer(args[1]);
            }
            if (target == null) {
                sender.sendMessage(Component.text("找不到在线玩家：" + args[1], NamedTextColor.RED));
                return;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            sender.sendMessage(Component.text("控制台请指定目标玩家：/" + label + " test <玩家>", NamedTextColor.YELLOW));
            return;
        }

        DeathSoundListener.PlayOutcome outcome = listener.playTestSound(target);
        String disabledNote = plugin.pluginConfig().enabled() ? "" : "（当前配置 enabled=false，仅试播）";

        switch (outcome.mode()) {
            case CUSTOM -> sender.sendMessage(Component.text(
                    "已为玩家 " + target.getName() + " 试播自定义默认音效：" + outcome.soundLabel() + disabledNote,
                    NamedTextColor.GREEN
            ));
            case FALLBACK -> sender.sendMessage(Component.text(
                    "玩家 " + target.getName() + " 未加载资源包，已试播原版兜底音效：" + outcome.soundLabel() + disabledNote,
                    NamedTextColor.AQUA
            ));
            case SILENT_NO_FALLBACK -> sender.sendMessage(Component.text(
                    "玩家 " + target.getName() + " 未加载资源包，且未配置兜底音效，未播放声音。" + disabledNote,
                    NamedTextColor.YELLOW
            ));
            case SILENT_NO_SOUND -> sender.sendMessage(Component.text(
                    "默认音效键为空或格式无效，未播放声音。" + disabledNote,
                    NamedTextColor.YELLOW
            ));
            case SILENT_ZERO_VOLUME -> sender.sendMessage(Component.text(
                    "当前配置 volume <= 0，未播放声音。" + disabledNote,
                    NamedTextColor.YELLOW
            ));
        }
    }

    private void sendUsage(CommandSender sender, String label) {
        sender.sendMessage(Component.text("DeathSound 用法：", NamedTextColor.GOLD));
        sender.sendMessage(Component.text("  /" + label + " reload - 重新加载配置文件", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("  /" + label + " test [玩家] - 给自己或指定玩家试播默认死亡音效", NamedTextColor.GRAY));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            return List.of();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> matches = new ArrayList<>();
            for (String sub : List.of("reload", "test")) {
                if (sub.startsWith(prefix)) {
                    matches.add(sub);
                }
            }
            return matches;
        }
        if (args.length == 2 && "test".equalsIgnoreCase(args[0])) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> players = new ArrayList<>();
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    players.add(online.getName());
                }
            }
            return players;
        }
        return List.of();
    }
}
