package dev.example.worldcore.command;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits the words of a command into tokens, where a double-quoted run is one token that may contain spaces.
 * Bukkit splits the arguments on spaces first, so the words are joined again before they are split here.
 */
final class Arguments {

    /**
     * One token.
     *
     * @param text the text, without the quotes
     * @param quoted whether the token was quoted
     */
    record Token(String text, boolean quoted) {
    }

    private Arguments() {
    }

    /**
     * Splits the text into tokens.
     *
     * @param text the words after the subcommand
     * @return the tokens, in order
     * @throws IllegalArgumentException if a quote is never closed
     */
    static List<Token> split(String text) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            if (Character.isWhitespace(text.charAt(i))) {
                i++;
                continue;
            }
            if (text.charAt(i) == '"') {
                int close = text.indexOf('"', i + 1);
                if (close < 0) {
                    throw new IllegalArgumentException("A quote is not closed. Close it with a second \" mark.");
                }
                tokens.add(new Token(text.substring(i + 1, close), true));
                i = close + 1;
            } else {
                int end = i;
                while (end < text.length() && !Character.isWhitespace(text.charAt(end))) {
                    end++;
                }
                tokens.add(new Token(text.substring(i, end), false));
                i = end;
            }
        }
        return tokens;
    }

    /**
     * Returns the text of the rest of the tokens as one name. A name with spaces must be quoted.
     *
     * @param tokens the tokens that make up the name
     * @return the name
     * @throws IllegalArgumentException if the name is several unquoted words
     */
    static String oneName(List<Token> tokens) {
        if (tokens.size() == 1) {
            return tokens.get(0).text();
        }
        throw new IllegalArgumentException("Put a name with spaces in quotes, such as \"Old Camp\".");
    }
}
