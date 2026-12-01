package cn.miaomc.catereconomy.core;

import java.util.UUID;

/** 一条不可修改的流水记录。PAY 类型中 uuid 为付款人、otherUuid 为收款人。 */
public final class Record {
    public enum Type {
        PAY,
        GIVE,
        TAKE,
        SET,
        RESET,
        VAULT_DEPOSIT,
        VAULT_WITHDRAW,
        /** 其他插件通过 CaterEconomyAPI 加钱。 */
        PLUGIN_DEPOSIT,
        /** 其他插件通过 CaterEconomyAPI 扣钱。 */
        PLUGIN_WITHDRAW,
        IMPORT,
        /** 其他插件通过 CaterEconomyAPI 在两个账户之间转账（同一事务，fee 销毁）。 */
        PLUGIN_TRANSFER
    }

    public final long id;
    public final long time;
    public final String currency;
    public final Type type;
    public final UUID uuid;
    public final String name;
    public final UUID otherUuid;
    public final String otherName;
    public final long amount;
    public final long fee;
    public final long balanceAfter;
    public final long otherBalanceAfter;
    public final String server;
    public final String actor;
    /** 幂等键（其他插件调用带幂等键的接口时写入）；没有为 null。 */
    public final String idem;

    public Record(
            long id,
            long time,
            String currency,
            Type type,
            UUID uuid,
            String name,
            UUID otherUuid,
            String otherName,
            long amount,
            long fee,
            long balanceAfter,
            long otherBalanceAfter,
            String server,
            String actor) {
        this(id, time, currency, type, uuid, name, otherUuid, otherName, amount, fee, balanceAfter, otherBalanceAfter, server, actor, null);
    }

    public Record(
            long id,
            long time,
            String currency,
            Type type,
            UUID uuid,
            String name,
            UUID otherUuid,
            String otherName,
            long amount,
            long fee,
            long balanceAfter,
            long otherBalanceAfter,
            String server,
            String actor,
            String idem) {
        this.id = id;
        this.time = time;
        this.currency = currency;
        this.type = type;
        this.uuid = uuid;
        this.name = name;
        this.otherUuid = otherUuid;
        this.otherName = otherName;
        this.amount = amount;
        this.fee = fee;
        this.balanceAfter = balanceAfter;
        this.otherBalanceAfter = otherBalanceAfter;
        this.server = server;
        this.actor = actor;
        this.idem = idem;
    }
}
