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
 * Admin command handler for {@code /ds reload}, {@code /ds test [player] [dance]},
 * and {@code /ds test dance}.
 */
public final class DeathSoundCommand implements CommandExecutor, TabCompleter {

    private static final String ADMIN_PERMISSION = "deathsound.admin";

    private final DeathSoundPlugin plugin;
    private final DeathSoundListener listener;
    private final DanceManager danceManager;

    public DeathSoundCommand(
            DeathSoundPlugin plugin,
            DeathSoundListener listener,
            DanceManager danceManager
    ) {
        this.plugin = plugin;
        this.listener = listener;
        this.danceManager = danceManager;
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
        String suffixLabel = cfg.victimSoundSuffix().isEmpty() ? "无" : cfg.victimSoundSuffix();

        sender.sendMessage(Component.text(
                "DeathSound 配置已重新加载："
                        + " 启用=" + (cfg.enabled() ? "是" : "否")
                        + "，默认音效=" + cfg.defaultSound()
                        + "，死者后缀=" + suffixLabel
                        + "，触发概率=" + cfg.chance()
                        + "，随机池=" + cfg.pool().size() + "首"
                        + "，兜底=" + fallbackLabel
                        + "，半径=" + cfg.radius()
                        + "，冷却=" + cfg.cooldownSeconds() + "s"
                        + "，复活停播=" + (cfg.stopOnRespawn() ? "是" : "否")
                        + "，跳舞=" + cfg.danceDurationSeconds() + "s/半径" + cfg.danceRadius()
                        + "/无敌=" + (cfg.danceInvulnerable() ? "是" : "否")
                        + "，规则数=" + cfg.rules().size()
                        + "，资源包=" + rpLabel,
                NamedTextColor.GREEN
        ));
    }

    private void handleTest(CommandSender sender, String label, String[] args) {
        boolean senderIsPlayer = sender instanceof Player;
        TestCommandArgs.ParseResult parsed = TestCommandArgs.parseFromFullArgs(args, senderIsPlayer);

        if (parsed.status() == TestCommandArgs.Status.CONSOLE_REQUIRES_TARGET) {
            sender.sendMessage(Component.text(
                    "控制台请指定目标玩家：/" + label + " test <玩家> [dance]",
                    NamedTextColor.YELLOW
            ));
            return;
        }
        if (parsed.status() == TestCommandArgs.Status.INVALID_USAGE) {
            sendUsage(sender, label);
            return;
        }

        Player target;
        if (parsed.isSelfTarget()) {
            target = (Player) sender;
        } else {
            target = Bukkit.getPlayerExact(parsed.targetPlayerName());
            if (target == null) {
                target = Bukkit.getPlayer(parsed.targetPlayerName());
            }
            if (target == null) {
                sender.sendMessage(Component.text("找不到在线玩家：" + parsed.targetPlayerName(), NamedTextColor.RED));
                return;
            }
        }

        DeathSoundConfig cfg = plugin.pluginConfig();
        DeathSoundListener.BroadcastOutcome broadcast = listener.playTestSound(target);
        DeathSoundListener.PlayOutcome targetOutcome = broadcast.targetOutcome();
        String disabledNote = cfg.enabled() ? "" : "（当前配置 enabled=false，仅试播）";
        String listenerSummary = "（共 " + broadcast.totalListeners() + " 名听众：目标 + "
                + broadcast.nearbyListeners() + " 名周围玩家）";

        switch (targetOutcome.mode()) {
            case CUSTOM -> sender.sendMessage(Component.text(
                    "已模拟玩家 " + target.getName() + " 死亡并播放自定义音效："
                            + targetOutcome.soundLabel() + listenerSummary + disabledNote,
                    NamedTextColor.GREEN
            ));
            case FALLBACK -> sender.sendMessage(Component.text(
                    "玩家 " + target.getName() + " 未加载资源包，已模拟死亡并播原版兜底音效："
                            + targetOutcome.soundLabel() + listenerSummary + disabledNote,
                    NamedTextColor.AQUA
            ));
            case SILENT_NO_FALLBACK -> {
                if (broadcast.nearbyListeners() > 0) {
                    sender.sendMessage(Component.text(
                            "玩家 " + target.getName() + " 未加载资源包且未配置兜底音效，但周围有 "
                                    + broadcast.nearbyListeners() + " 名玩家听到了音效（共 "
                                    + broadcast.totalListeners() + " 名听众）。" + disabledNote,
                            NamedTextColor.AQUA
                    ));
                } else {
                    sender.sendMessage(Component.text(
                            "玩家 " + target.getName() + " 未加载资源包，且未配置兜底音效，未播放声音（共 0 名听众）。"
                                    + disabledNote,
                            NamedTextColor.YELLOW
                    ));
                }
            }
            case SILENT_NO_SOUND -> sender.sendMessage(Component.text(
                    "默认音效键为空或格式无效，未播放声音（共 0 名听众）。" + disabledNote,
                    NamedTextColor.YELLOW
            ));
            case SILENT_ZERO_VOLUME -> sender.sendMessage(Component.text(
                    "当前配置 volume <= 0，未播放声音（共 0 名听众）。" + disabledNote,
                    NamedTextColor.YELLOW
            ));
        }

        if (parsed.dance()) {
            DanceManager.DanceTriggerResult danceResult = danceManager.triggerDance(target, cfg);
            if (danceResult.durationTicks() <= 0L) {
                sender.sendMessage(Component.text(
                        "当前配置 dance.duration-seconds <= 0，未触发跳舞。",
                        NamedTextColor.YELLOW
                ));
            } else {
                String extendedNote = danceResult.extendedCount() > 0
                        ? "，其中延长 " + danceResult.extendedCount() + " 个"
                        : "";
                sender.sendMessage(Component.text(
                        "已触发强制跳舞：共 " + danceResult.totalAffected() + " 个目标"
                                + "（玩家 " + danceResult.playerCount()
                                + "，生物 " + danceResult.mobCount()
                                + extendedNote + "），持续 "
                                + danceResult.durationSeconds() + "s，半径 "
                                + cfg.danceRadius() + " 格，无敌="
                                + (cfg.danceInvulnerable() ? "开" : "关") + "。",
                        NamedTextColor.LIGHT_PURPLE
                ));
            }
        }
    }

    private void sendUsage(CommandSender sender, String label) {
        sender.sendMessage(Component.text("DeathSound 用法：", NamedTextColor.GOLD));
        sender.sendMessage(Component.text("  /" + label + " reload - 重新加载配置文件", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("  /" + label + " test [玩家] [dance] - 模拟完整死亡播音（可选加 dance 触发强制跳舞）", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("  /" + label + " test dance - 对自己模拟死亡播音并触发范围内强制跳舞", NamedTextColor.GRAY));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            return List.of();
        }
        List<String> onlineNames = new ArrayList<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            onlineNames.add(online.getName());
        }
        return TestCommandArgs.tabComplete(args, onlineNames);
    }
}
