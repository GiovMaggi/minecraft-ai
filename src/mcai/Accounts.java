package mcai;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

/** Asks once which Prism account is yours and which one is the bot's, and remembers both. */
final class Accounts {
    record Choice(String player, String bot) {}

    private final List<Prism.Account> accounts;
    private final Settings settings;
    private final BufferedReader input;

    Accounts(List<Prism.Account> accounts, Settings settings, BufferedReader input) {
        this.accounts = accounts;
        this.settings = settings;
        this.input = input;
    }

    Choice remembered() {
        return new Choice(settings.get("playerAccount", ""), settings.get("botAccount", ""));
    }

    /** Uses the remembered accounts; asks for whichever is missing, gone from Prism or used twice. */
    Choice choose(boolean askAgain) {
        if (accounts.stream().map(account -> account.name().toLowerCase(java.util.Locale.ROOT)).distinct().count() < 2) {
            throw new Problem("Prism Launcher needs two accounts: yours and one for the bot. It has "
                + (accounts.isEmpty() ? "none" : "only " + accounts.getFirst().name()) + ".\n"
                + "In Prism: Accounts > Manage Accounts > Add Offline, pick any name, then run this again.");
        }
        if (accounts.stream().noneMatch(Prism.Account::offline)) {
            throw new Problem("The bot needs an offline Prism account. In Prism: Accounts > Manage Accounts > Add Offline.");
        }
        Choice before = remembered();
        String player = askAgain ? "" : before.player;
        String bot = askAgain ? "" : before.bot;
        if (!player.isEmpty() && Prism.account(accounts, player) == null) {
            System.out.println("Your account \"" + player + "\" is no longer in Prism Launcher.");
            player = "";
        }
        Prism.Account botAccount = Prism.account(accounts, bot);
        if (!bot.isEmpty() && (botAccount == null || !botAccount.offline())) {
            System.out.println("The bot's saved account \"" + bot + "\" is no longer an offline account in Prism Launcher.");
            bot = "";
        }
        if (!bot.isEmpty() && bot.equalsIgnoreCase(player)) bot = "";
        if (!player.isEmpty() && !bot.isEmpty()) return new Choice(player, bot);

        System.out.println("Accounts in Prism Launcher: " + accounts.stream().map(Prism.Account::name).collect(Collectors.joining(", ")));
        if (player.isEmpty()) player = ask("Type the name of YOUR account, exactly as shown", bot, "the bot's account", false);
        if (bot.isEmpty()) bot = ask("Type the name of the offline account for the BOT, exactly as shown", player, "your own account", true);
        settings.setAccounts(player, bot);
        System.out.println("Remembered. To choose again later, run this with: accounts\n");
        return new Choice(player, bot);
    }

    private String ask(String question, String taken, String takenBy, boolean offlineRequired) {
        while (true) {
            System.out.print(question + ": ");
            System.out.flush();
            String line;
            try {
                line = input.readLine();
            } catch (IOException e) {
                line = null;
            }
            if (line == null) {
                System.out.println();
                throw new Problem("No account name was typed. Run this in a terminal window, so it can ask you.");
            }
            String name = line.strip();
            String problem = check(accounts, name, taken, takenBy);
            if (problem == null && offlineRequired && !Prism.account(accounts, name).offline()) {
                problem = "Choose an offline Prism Launcher account for the bot.";
            }
            if (problem == null && !offlineRequired && taken.isEmpty()
                    && accounts.stream().noneMatch(account -> account.offline() && !account.name().equalsIgnoreCase(name))) {
                problem = "Choose a player account that leaves a separate offline account for the bot.";
            }
            if (problem == null) return name;
            System.out.println("  " + problem);
        }
    }

    /** What is wrong with a typed name, or null when it is fine. */
    static String check(List<Prism.Account> accounts, String name, String taken, String takenBy) {
        if (name.isEmpty()) return "Please type a name.";
        if (Prism.account(accounts, name) == null) {
            for (Prism.Account account : accounts) {
                if (account.name().equalsIgnoreCase(name)) return "Capital letters matter: did you mean " + account.name() + "?";
            }
            return "There is no account called \"" + name + "\" in Prism Launcher.";
        }
        if (name.equalsIgnoreCase(taken)) return "\"" + name + "\" is already " + takenBy + ". You and the bot need different accounts.";
        return null;
    }
}
