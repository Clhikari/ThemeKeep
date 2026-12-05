package dev.themekeep.shared;

import java.util.HashSet;

/* JADX INFO: loaded from: classes.dex */
public final class StrictJson {
    private int pos;
    private final String text;
    private int values;

    private StrictJson(String str) {
        this.text = str;
    }

    public static void validate(String str) {
        StrictJson strictJson = new StrictJson(str);
        strictJson.value(0);
        strictJson.ws();
        if (strictJson.pos != str.length()) {
            strictJson.bad();
        }
    }

    private void ws() {
        while (this.pos < this.text.length() && " \t\r\n".indexOf(this.text.charAt(this.pos)) >= 0) {
            this.pos++;
        }
    }

    private char peek() {
        if (this.pos >= this.text.length()) {
            bad();
        }
        return this.text.charAt(this.pos);
    }

    private void expect(char c) {
        ws();
        if (peek() != c) {
            bad();
        }
        this.pos++;
    }

    /* JADX WARN: Code duplicated, block: B:6:0x000e  */
    private void value(int i) {
        if (i <= 8) {
            int i2 = this.values + 1;
            this.values = i2;
            if (i2 > 4096) {
                bad();
            }
        } else {
            bad();
        }
        ws();
        char cPeek = peek();
        if (cPeek == '{') {
            this.pos++;
            ws();
            HashSet hashSet = new HashSet();
            if (peek() == '}') {
                this.pos++;
                return;
            }
            while (true) {
                ws();
                if (!hashSet.add(string())) {
                    bad();
                }
                expect(':');
                value(i + 1);
                ws();
                char cPeek2 = peek();
                this.pos++;
                if (cPeek2 == '}') {
                    return;
                }
                if (cPeek2 != ',') {
                    bad();
                }
            }
        } else {
            if (cPeek != '[') {
                if (cPeek == '\"') {
                    string();
                    return;
                }
                if (cPeek == 't') {
                    literal("true");
                    return;
                }
                if (cPeek == 'f') {
                    literal("false");
                    return;
                }
                if (cPeek == 'n') {
                    literal("null");
                    return;
                }
                int i3 = this.pos;
                if (cPeek == '-') {
                    this.pos = i3 + 1;
                    cPeek = peek();
                }
                if (cPeek == '0') {
                    this.pos++;
                } else if (cPeek < '1' || cPeek > '9') {
                    bad();
                } else {
                    do {
                        int i4 = this.pos + 1;
                        this.pos = i4;
                        if (i4 >= this.text.length() || this.text.charAt(this.pos) < '0') {
                            break;
                        }
                    } while (this.text.charAt(this.pos) <= '9');
                }
                if (this.pos < this.text.length() && ".eE0123456789".indexOf(this.text.charAt(this.pos)) >= 0) {
                    bad();
                }
                try {
                    Long.parseLong(this.text.substring(i3, this.pos));
                    return;
                } catch (NumberFormatException unused) {
                    bad();
                    return;
                }
            }
            this.pos++;
            ws();
            if (peek() == ']') {
                this.pos++;
                return;
            }
            while (true) {
                value(i + 1);
                ws();
                char cPeek3 = peek();
                this.pos++;
                if (cPeek3 == ']') {
                    return;
                }
                if (cPeek3 != ',') {
                    bad();
                }
            }
        }
    }

    private String string() {
        if (peek() != '\"') {
            bad();
        }
        this.pos++;
        StringBuilder sb = new StringBuilder();
        while (true) {
            char cPeek = peek();
            this.pos++;
            if (cPeek == '\"') {
                return sb.toString();
            }
            if (cPeek < ' ') {
                bad();
            }
            if (cPeek == '\\') {
                cPeek = peek();
                this.pos++;
                if (cPeek != '\"' && cPeek != '/' && cPeek != '\\') {
                    if (cPeek == 'b') {
                        cPeek = '\b';
                    } else if (cPeek == 'f') {
                        cPeek = '\f';
                    } else if (cPeek == 'n') {
                        cPeek = '\n';
                    } else if (cPeek == 'r') {
                        cPeek = '\r';
                    } else if (cPeek == 't') {
                        cPeek = '\t';
                    } else if (cPeek != 'u') {
                        bad();
                    } else {
                        int i = 0;
                        for (int i2 = 0; i2 < 4; i2++) {
                            char cPeek2 = peek();
                            this.pos++;
                            int iDigit = Character.digit(cPeek2, 16);
                            if (iDigit < 0 || cPeek2 > 127) {
                                bad();
                            }
                            i = (i << 4) | iDigit;
                        }
                        cPeek = (char) i;
                    }
                }
            }
            if (Character.isSurrogate(cPeek)) {
                bad();
            }
            sb.append(cPeek);
        }
    }

    private void literal(String str) {
        if (!this.text.startsWith(str, this.pos)) {
            bad();
        }
        this.pos += str.length();
    }

    private void bad() {
        throw new IllegalArgumentException("invalid configuration JSON");
    }
}
