package com.redcell.soat.services;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lee la póliza por filas, en el orden en que el PDF dibuja el texto (sin reordenar por posición).
 *
 * <p>Ordenar por posición mezcla las letras de columnas vecinas cuando un texto largo invade la columna
 * de al lado (por ejemplo «TAXIS Y MICROBUSES URBANOS» sobre «PUBLICO» y «1197»), y en los SOAT de
 * Seguros Mundial las etiquetas ni siquiera son texto: solo están los valores. En el orden original cada
 * valor sale entero y en una fila reconocible por su forma: la del vehículo (placa, clase, servicio,
 * cilindraje, modelo) y la del tomador (nombre, teléfono, tipo y número de documento).
 *
 * <p>Si el PDF no tiene esa forma, {@link #leerBloqueDeValores} devuelve {@code null} y el extractor
 * conserva lo que leyó con el método anterior.
 */
final class LectorFilasSoat {

    /** Cualquier PDF con más líneas que esto no es una póliza. */
    private static final int MAX_LINEAS = 1_500;
    private static final int MAX_LARGO_LINEA = 300;

    private static final String PLACA = "[A-Z]{3}\\d{2}[A-Z\\d]|\\d{3}[A-Z]{3}";

    /** Placa, clase, servicio, cilindraje y (a veces) modelo en una misma fila. La clase puede venir pegada al servicio. */
    private static final Pattern FILA_VEHICULO = Pattern.compile(
            "(?:^|\\s)(" + PLACA + ")\\s+(.{2,70}?)\\s*(PARTICULAR|PUBLICO|OFICIAL|ESPECIAL|DIPLOMATICO|ESCOLAR)"
                    + "\\s+(\\d{1,2}[.,]\\d{3}|\\d{1,5})(?:\\s+((?:19|20)\\d{2}))?$");

    /** Motor, chasis, VIN (el VIN a veces falta) y capacidad en toneladas. */
    private static final Pattern FILA_MOTOR = Pattern.compile(
            "^([A-Z0-9]{4,})\\s+([A-Z0-9]{4,})(?:\\s+([A-Z0-9]{4,}))?\\s+(\\d{1,3}(?:[.,]\\d{1,2})?)$");

    /** Nombre, teléfono (a veces oculto con asteriscos), tipo y número de documento, ciudad. */
    private static final Pattern FILA_TOMADOR = Pattern.compile(
            "^(.+?)\\s+(\\*{2,12}\\d{1,6}|[X#]{2,12}\\d{1,6}|\\d{7,10})\\s+(CC|CE|TI|NIT|PA|RC|PEP|PPT|NUIP|TE)\\s+(\\d{4,12})(?:\\s+.+)?$");

    private static final Pattern SOLO_FECHAS = Pattern.compile("^(?:\\d{4}\\s+\\d{1,2}\\s+\\d{1,2}\\s*){2,3}$");

    /** Fechas fila por fila: «2026 03 18 2026 03 19 2027 03 18» (expedición, desde y hasta). */
    private static final Pattern FECHAS_POR_FILA = Pattern.compile(
            "^(\\d{4}) (\\d{1,2}) (\\d{1,2}) (\\d{4}) (\\d{1,2}) (\\d{1,2})(?: (\\d{4}) (\\d{1,2}) (\\d{1,2}))?$");

    /**
     * Fechas por columnas: el PDF dibuja los tres años, luego los tres meses y luego los tres días, y al
     * leerlo en orden quedan pegados los extremos: «2026 2026 202703 03 0318 19 18».
     */
    private static final Pattern FECHAS_POR_COLUMNA = Pattern.compile(
            "^(\\d{4}) ?(\\d{4}) ?(\\d{4}) ?(\\d{2}) ?(\\d{2}) ?(\\d{2}) ?(\\d{2}) ?(\\d{2}) ?(\\d{2})$");

    /** El encabezado con las fechas está al inicio; más abajo no se busca para no tomar otro número por fecha. */
    private static final int LINEAS_DEL_ENCABEZADO = 40;
    private static final Pattern SOLO_ANIO = Pattern.compile("^(?:19|20)\\d{2}$");
    private static final Pattern SOLO_ENTERO_CORTO = Pattern.compile("^\\d{1,3}$");
    private static final Pattern SOLO_NUMEROS = Pattern.compile("^[\\d\\s.\\-,/]*$");
    private static final Pattern NOMBRE_VALIDO = Pattern.compile("^[\\p{L} .,'\\-]{3,80}$");

    record Lectura(
            String placa,
            String clase,
            Integer cilindraje,
            Integer modelo,
            String marca,
            String linea,
            BigDecimal capacidadToneladas,
            String propietario,
            String telefono,
            String tipoDocumento,
            Long documento) {
    }

    /** Vigencia de la póliza: primer y último día cubiertos. */
    record Vigencia(LocalDate desde, LocalDate hasta) {
    }

    private record Linea(String cruda, String limpia) {
    }

    private LectorFilasSoat() {
    }

    /**
     * Lee la vigencia de la fila de fechas del encabezado cuando el método por etiquetas no pudo (el texto
     * ordenado por posición mezcla los números de las tres columnas). Devuelve {@code null} si no hay una fila
     * de fechas, o si las fechas leídas no tienen sentido: es mejor dejar la vigencia vacía que equivocarla.
     */
    static Vigencia leerVigencia(String textoEnOrden) {
        List<Linea> lineas = lineas(textoEnOrden);
        for (int i = 0; i < Math.min(lineas.size(), LINEAS_DEL_ENCABEZADO); i++) {
            String texto = lineas.get(i).limpia();

            Matcher fila = FECHAS_POR_FILA.matcher(texto);
            if (fila.matches()) {
                LocalDate primera = fecha(fila.group(1), fila.group(2), fila.group(3));
                LocalDate segunda = fecha(fila.group(4), fila.group(5), fila.group(6));
                if (fila.group(7) == null) {
                    return vigenciaCoherente(null, primera, segunda);
                }
                return vigenciaCoherente(primera, segunda, fecha(fila.group(7), fila.group(8), fila.group(9)));
            }

            Matcher columna = FECHAS_POR_COLUMNA.matcher(texto);
            if (columna.matches()) {
                LocalDate expedicion = fecha(columna.group(1), columna.group(4), columna.group(7));
                LocalDate desde = fecha(columna.group(2), columna.group(5), columna.group(8));
                LocalDate hasta = fecha(columna.group(3), columna.group(6), columna.group(9));
                return vigenciaCoherente(expedicion, desde, hasta);
            }
        }
        return null;
    }

    /** «Desde» no puede ser posterior a «hasta» ni anterior a la expedición, y la póliza no dura más de un año. */
    private static Vigencia vigenciaCoherente(LocalDate expedicion, LocalDate desde, LocalDate hasta) {
        if (desde == null || hasta == null || hasta.isBefore(desde) || hasta.isAfter(desde.plusYears(1))) {
            return null;
        }
        if (expedicion != null && desde.isBefore(expedicion)) {
            return null;
        }
        return new Vigencia(desde, hasta);
    }

    private static LocalDate fecha(String anio, String mes, String dia) {
        try {
            return LocalDate.of(Integer.parseInt(anio), Integer.parseInt(mes), Integer.parseInt(dia));
        } catch (DateTimeException | NumberFormatException e) {
            return null;
        }
    }

    /** Devuelve los valores de la póliza o {@code null} si el texto no tiene el bloque de valores esperado. */
    static Lectura leerBloqueDeValores(String textoEnOrden) {
        List<Linea> lineas = lineas(textoEnOrden);

        int iVehiculo = -1;
        Matcher vehiculo = null;
        for (int i = 0; i < lineas.size(); i++) {
            Matcher m = FILA_VEHICULO.matcher(lineas.get(i).limpia());
            if (m.find()) {
                iVehiculo = i;
                vehiculo = m;
                break;
            }
        }
        if (vehiculo == null) {
            return null;
        }

        int iMotor = -1;
        Matcher motor = null;
        int iTomador = -1;
        Matcher tomador = null;
        for (int i = iVehiculo + 1; i < lineas.size(); i++) {
            Matcher mm = FILA_MOTOR.matcher(lineas.get(i).limpia());
            if (motor == null && mm.matches()) {
                iMotor = i;
                motor = mm;
            }
            Matcher mt = FILA_TOMADOR.matcher(lineas.get(i).limpia());
            if (tomador == null && mt.matches()) {
                iTomador = i;
                tomador = mt;
            }
            if (motor != null && tomador != null) {
                break;
            }
        }
        // Sin la fila del tomador ni la del motor no hay certeza de estar ante este formato.
        if (motor == null && tomador == null) {
            return null;
        }

        String placa = vehiculo.group(1);
        String clase = vehiculo.group(2).trim();
        Integer cilindraje = enteroConMiles(vehiculo.group(4));
        Integer modelo = vehiculo.group(5) != null ? Integer.valueOf(vehiculo.group(5)) : null;

        // Entre la fila del vehículo y la del motor están pasajeros, marca, línea y carrocería.
        int finVentana = iMotor >= 0 ? iMotor : (iTomador >= 0 ? iTomador : Math.min(lineas.size(), iVehiculo + 8));
        List<String> textos = new ArrayList<>();
        boolean pasajerosLeidos = false;
        for (int i = iVehiculo + 1; i < finVentana; i++) {
            Linea l = lineas.get(i);
            String limpia = l.limpia();
            if (SOLO_FECHAS.matcher(limpia).matches() || limpia.startsWith("HASTA") || limpia.startsWith("DESDE")) {
                continue;
            }
            if (modelo == null && SOLO_ANIO.matcher(limpia).matches()) {
                modelo = Integer.valueOf(limpia);
                continue;
            }
            if (SOLO_NUMEROS.matcher(limpia).matches() && (limpia.length() >= 5 || !limpia.matches("\\d+"))) {
                continue; // continuación del número de póliza: «123456789», «98765432 -»
            }
            if (!pasajerosLeidos && textos.isEmpty() && SOLO_ENTERO_CORTO.matcher(limpia).matches()) {
                pasajerosLeidos = true; // el número de pasajeros va antes que la marca
                continue;
            }
            if (limpia.contains("CARROCERIA")) {
                continue; // «SIN CARROCERIA»
            }
            String valor = l.cruda();
            if (textos.isEmpty() && !pasajerosLeidos) {
                // Pasajeros en la misma fila que la marca («5 HYUNDAI»): una marca no empieza por un número suelto.
                valor = valor.replaceFirst("^\\d{1,2}\\s+(?=\\D)", "");
            }
            textos.add(valor);
        }
        String marca = textos.size() > 0 ? textos.get(0) : null;
        String linea = textos.size() > 1 ? textos.get(1) : null;

        BigDecimal capacidad = null;
        if (motor != null) {
            capacidad = toneladas(motor.group(4));
        }

        String propietario = null;
        String telefono = null;
        String tipoDocumento = null;
        Long documento = null;
        if (tomador != null) {
            Linea fila = lineas.get(iTomador);
            // El nombre se toma de la línea con tildes y eñes, no de la normalizada.
            String nombre = fila.cruda().substring(tomador.start(1), tomador.end(1)).trim();
            if (NOMBRE_VALIDO.matcher(nombre).matches()) {
                propietario = nombre.replaceAll("\\s*,\\s*", ", ").replaceAll("\\s+", " ");
            }
            telefono = tomador.group(2);
            tipoDocumento = tomador.group(3);
            documento = Long.valueOf(tomador.group(4));
        }

        return new Lectura(placa, clase, cilindraje, modelo, marca, linea, capacidad,
                propietario, telefono, tipoDocumento, documento);
    }

    /**
     * Formato de Previsora: la etiqueta y el valor van en líneas separadas
     * («MARCA TOYOTA», «LÍNEA», «VEHICULO SAMURAI», «CARROCERÍA», «STATION WAGON»).
     * Devuelve {marca, línea} o {@code null} si no encuentra ambas.
     */
    static String[] leerMarcaLineaEtiquetadas(String textoEnOrden) {
        List<Linea> lineas = lineas(textoEnOrden);
        String marca = null;
        String linea = null;
        for (int i = 0; i < lineas.size(); i++) {
            String limpia = lineas.get(i).limpia();
            String cruda = lineas.get(i).cruda();
            if (marca == null && limpia.startsWith("MARCA ") && limpia.length() > 6) {
                marca = cruda.substring(6).trim();
            } else if (linea == null && (limpia.equals("LINEA") || limpia.equals("LINEA VEHICULO"))) {
                int j = i + 1;
                if (limpia.equals("LINEA") && j < lineas.size() && lineas.get(j).limpia().equals("VEHICULO")) {
                    j++;
                }
                if (j < lineas.size()) {
                    String valor = lineas.get(j).cruda();
                    String valorLimpio = lineas.get(j).limpia();
                    if (valorLimpio.startsWith("VEHICULO ")) {
                        valor = valor.substring(9);
                    }
                    valor = valor.trim();
                    if (!valor.isEmpty() && !valorLimpio.startsWith("CARROCERIA")) {
                        linea = valor;
                    }
                }
            }
        }
        return marca != null && linea != null ? new String[] {marca, linea} : null;
    }

    private static List<Linea> lineas(String texto) {
        List<Linea> resultado = new ArrayList<>();
        if (texto == null) {
            return resultado;
        }
        for (String bruta : texto.split("\\R", MAX_LINEAS + 1)) {
            if (resultado.size() >= MAX_LINEAS) {
                break;
            }
            String cruda = Normalizer.normalize(bruta, Normalizer.Form.NFC)
                    .toUpperCase(Locale.ROOT)
                    .replace(' ', ' ')
                    .replaceAll("\\s+", " ")
                    .trim();
            if (cruda.isEmpty() || cruda.length() > MAX_LARGO_LINEA) {
                continue;
            }
            resultado.add(new Linea(cruda, sinTildes(cruda)));
        }
        return resultado;
    }

    /** Quita tildes y eñes carácter por carácter: la línea normalizada mide lo mismo que la original. */
    private static String sinTildes(String texto) {
        StringBuilder sb = new StringBuilder(texto.length());
        for (int i = 0; i < texto.length(); i++) {
            char c = texto.charAt(i);
            if (c < 128) {
                sb.append(c);
                continue;
            }
            char base = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD).charAt(0);
            sb.append(base < 128 && Character.isLetter(base) ? base : c);
        }
        return sb.toString();
    }

    /** «124» → 124; «4.500» → 4500. */
    private static Integer enteroConMiles(String texto) {
        try {
            return Integer.valueOf(texto.replace(".", "").replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal toneladas(String texto) {
        try {
            return new BigDecimal(texto.replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
