package dev.deathsound;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Paper 26.3 plugin that plays a configurable death sound/music for the dying player
 * and nearby players within range.
 */
public final class DeathSoundPlugin extends JavaPlugin {

    private final CooldownTracker cooldownTracker = new CooldownTracker();
    private final ResourcePackTracker resourcePackTracker = new ResourcePackTracker();
    private volatile DeathSoundConfig pluginConfig;
    private DeathSoundListener listener;
    private DanceManager danceManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadPluginConfig();

        this.listener = new DeathSoundListener(this, cooldownTracker, resourcePackTracker);
        this.danceManager = new DanceManager(this);
        getServer().getPluginManager().registerEvents(listener, this);
        getServer().getPluginManager().registerEvents(danceManager, this);

        PluginCommand dsCommand = getCommand("ds");
        if (dsCommand != null) {
            DeathSoundCommand executor = new DeathSoundCommand(this, listener, danceManager);
            dsCommand.setExecutor(executor);
            dsCommand.setTabCompleter(executor);
        } else {
            getLogger().warning("未在 plugin.yml 中找到命令 ds，命令注册失败。");
        }

        String suffixLabel = pluginConfig.victimSoundSuffix().isEmpty()
                ? "无"
                : pluginConfig.victimSoundSuffix();

        getLogger().info("DeathSound 已启用（默认音效=" + pluginConfig.defaultSound()
                + "，死者后缀=" + suffixLabel
                + "，触发概率=" + pluginConfig.chance()
                + "，随机池=" + pluginConfig.pool().size() + "首"
                + "，半径=" + pluginConfig.radius()
                + "，冷却=" + pluginConfig.cooldownSeconds() + "s"
                + "，复活停播=" + (pluginConfig.stopOnRespawn() ? "是" : "否")
                + "，跳舞=" + pluginConfig.danceDurationSeconds() + "s/半径" + pluginConfig.danceRadius()
                + "/无敌=" + (pluginConfig.danceInvulnerable() ? "是" : "否")
                + "，规则数=" + pluginConfig.rules().size() + "）。");
    }

    @Override
    public void onDisable() {
        if (danceManager != null) {
            danceManager.restoreAll();
        }
        if (listener != null) {
            listener.clearRuntimeState();
        }
    }

    public void reloadPluginConfig() {
        reloadConfig();
        this.pluginConfig = DeathSoundConfig.load(getConfig(), getLogger());
    }

    public DeathSoundConfig pluginConfig() {
        return pluginConfig;
    }
}
