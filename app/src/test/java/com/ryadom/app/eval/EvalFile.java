package com.ryadom.app.eval;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Таблицы из src/test/resources/eval: столбцы через «;», строки с # — пояснения. */
public final class EvalFile {

    private EvalFile() {
    }

    public static List<String[]> rows(String name) {
        List<String[]> result = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                EvalFile.class.getResourceAsStream("/eval/" + name), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                if (line.trim().isEmpty() || line.startsWith("#")) continue;
                String[] cells = line.split(";", -1);
                for (int i = 0; i < cells.length; i++) cells[i] = cells[i].trim();
                result.add(cells);
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return result;
    }
}
