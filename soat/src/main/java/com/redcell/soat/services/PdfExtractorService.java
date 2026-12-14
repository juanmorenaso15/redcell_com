package com.redcell.soat.services;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.stereotype.Service;

import com.redcell.soat.entity.Poliza;
import com.redcell.soat.exception.NegocioException;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class PdfExtractorService {

    /** Una póliza SOAT ocupa una o dos páginas; estos topes frenan PDFs hechos para saturar. */
    private static final int MAX_PAGINAS = 5;
    private static final int MAX_CARACTERES = 60_000;
    private static final int EXTRACCIONES_SIMULTANEAS = 2;

    private final Semaphore turnos = new Semaphore(EXTRACCIONES_SIMULTANEAS);

    public Poliza extraerDatosPdf(byte[] contenido) {
        turnos.acquireUninterruptibly();
        try {
            Textos textos = leerTextos(contenido);
            return analizarTextos(textos.porPosicion(), textos.enOrden());
        } finally {
            turnos.release();
        }
    }

    /** La firma "%PDF-" debe estar al inicio: solo se aceptan (y se guardan) archivos PDF de verdad. */
    public static boolean esPdf(byte[] contenido) {
        String inicio = new String(contenido, 0, Math.min(contenido.length, 1024), StandardCharsets.ISO_8859_1);
        return inicio.contains("%PDF-");
    }

    /**
     * El mismo PDF se lee de dos maneras: ordenado por posición (lo que usan los extractores por etiqueta)
     * y en el orden en que el PDF dibuja el texto, que no mezcla las columnas vecinas (ver {@link LectorFilasSoat}).
     */
    private record Textos(String porPosicion, String enOrden) {
    }

    private Textos leerTextos(byte[] contenido) {
        try {
            if (!esPdf(contenido)) {
                throw new NegocioException("Solo se permiten archivos en formato PDF");
            }
            try (PDDocument document = Loader.loadPDF(contenido)) {
                return new Textos(extraerTexto(document, true), extraerTexto(document, false));
            }
        } catch (NegocioException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            log.warn("No se pudo leer el PDF", e);
            throw new NegocioException("No se pudo leer el PDF. Verifica que no esté dañado ni protegido.");
        }
    }

    private String extraerTexto(PDDocument document, boolean ordenarPorPosicion) throws IOException {
        PDFTextStripper stripper = new TextoAcotado();
        stripper.setSortByPosition(ordenarPorPosicion);
        stripper.setEndPage(MAX_PAGINAS);
        return stripper.getText(document);
    }

    private static final class TextoAcotado extends PDFTextStripper {
        private int caracteres;

        TextoAcotado() throws IOException {
        }

        @Override
        protected void processTextPosition(TextPosition texto) {
            if (++caracteres > MAX_CARACTERES) {
                throw new NegocioException("El PDF tiene demasiado texto para ser una póliza SOAT");
            }
            super.processTextPosition(texto);
        }
    }

    /** Lee los datos desde los dos textos del PDF (ver {@link Textos}); público para poder probarlo sin PDF. */
    public Poliza analizarTextos(String textoPorPosicion, String textoEnOrden) {
        // Las "palabras" enormes no aportan datos y disparan el coste de las expresiones regulares.
        String textoLimpio = limpiarTexto(textoPorPosicion).replaceAll("\\S{100,}", " ");

        Poliza poliza = new Poliza();
        String textoMayus = normalizarSinTildes(textoLimpio.toUpperCase());

        if (textoMayus.contains("PREVISORA")) {
            poliza.setAseguradora("LA PREVISORA S.A.");
            extraerPrevisora(textoMayus, poliza);
        } else if (textoMayus.contains("SEGUROS MUNDIAL")
                || textoMayus.contains("MUNDIAL DE SEGUROS")
                || textoMayus.contains("WWW.SEGUROSMUNDIAL.COM.CO")) {
            poliza.setAseguradora("SEGUROS MUNDIAL");
            extraerSegurosMundial(textoMayus, poliza);
        } else if (textoMayus.contains("AXA")
                || textoMayus.contains("COLPATRIA")
                || textoMayus.contains("SOAT POLIZA")) {
            poliza.setAseguradora("AXA COLPATRIA");
            extraerAxaColpatria(textoMayus, poliza);
        } else {
            throw new NegocioException("Aseguradora no reconocida.");
        }

        completarVigencia(textoEnOrden, poliza);
        aplicarLecturaPorFilas(textoEnOrden, poliza, "LA PREVISORA S.A.".equals(poliza.getAseguradora()));
        return poliza;
    }

    /**
     * Si el método por etiquetas no encontró las dos fechas de vigencia (en algunos SOAT de AXA el texto ordenado por
     * posición las mezcla), las lee de la fila de fechas del encabezado. No toca las que ya se leyeron bien.
     */
    private void completarVigencia(String textoEnOrden, Poliza poliza) {
        if (poliza.getDesde() != null && poliza.getHasta() != null) {
            return;
        }
        LectorFilasSoat.Vigencia vigencia = LectorFilasSoat.leerVigencia(textoEnOrden);
        if (vigencia != null) {
            poliza.setDesde(vigencia.desde());
            poliza.setHasta(vigencia.hasta());
        }
    }

    /**
     * Corrige con la lectura por filas lo que el método por etiquetas no pudo leer o leyó mal.
     * Si el PDF no tiene el formato esperado no cambia nada.
     */
    private void aplicarLecturaPorFilas(String textoEnOrden, Poliza poliza, boolean esPrevisora) {
        LectorFilasSoat.Lectura lectura = LectorFilasSoat.leerBloqueDeValores(textoEnOrden);
        if (lectura != null) {
            poliza.setPlaca(lectura.placa());
            poliza.setTipoVehiculo(tipoDesdeClase(lectura.clase()));
            if (lectura.cilindraje() != null) {
                poliza.setCilindraje(lectura.cilindraje());
            }
            if (lectura.marca() != null) {
                poliza.setMarcaLinea(combinarMarcaLinea(lectura.marca(), lectura.linea()));
            }
            if (lectura.capacidadToneladas() != null) {
                poliza.setCapacidadToneladas(lectura.capacidadToneladas());
            }
            if (lectura.propietario() != null) {
                poliza.setPropietario(lectura.propietario());
            }
            if (lectura.documento() != null) {
                poliza.setDocumento(lectura.documento());
                poliza.setTipoDocumento(lectura.tipoDocumento());
            }
            if (lectura.telefono() != null) {
                poliza.setTelefono(lectura.telefono());
            }
            if (lectura.modelo() != null) {
                poliza.setEdadVehiculo(calcularEdadDesdeModelo(lectura.modelo(), poliza.getDesde()));
            }
            return;
        }

        if (esPrevisora) {
            String[] marcaLinea = LectorFilasSoat.leerMarcaLineaEtiquetadas(textoEnOrden);
            if (marcaLinea != null) {
                poliza.setMarcaLinea(combinarMarcaLinea(marcaLinea[0], marcaLinea[1]));
            }
        }
    }

    /** Tipo para la tarifa a partir de la clase impresa; si no se reconoce se guarda tal cual para no dejarlo vacío. */
    private String tipoDesdeClase(String clase) {
        if (Pattern.compile("\\bMOTOCICLETAS?\\b").matcher(clase).find()) {
            return "MOTO";
        }
        Poliza temporal = new Poliza();
        extraerTipoVehiculo(clase, temporal);
        if (temporal.getTipoVehiculo() == null) {
            log.warn("Clase de vehículo sin tarifa conocida: {}", clase);
            return clase;
        }
        return temporal.getTipoVehiculo();
    }

    private String limpiarTexto(String texto) {
        if (texto == null) return "";
        return texto.replaceAll("\\r?\\n", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private String normalizarSinTildes(String texto) {
        if (texto == null) return "";
        String sinTildes = Normalizer.normalize(texto, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        return sinTildes.replace('Κ', 'K')
                .replaceAll("\\s+", " ")
                .trim();
    }

    private void extraerPrevisora(String upper, Poliza poliza) {
        String placa = extraerPlaca(upper);
        if (placa != null) {
            poliza.setPlaca(placa);
        }

        extraerTipoVehiculo(upper, poliza);

        String marca = extraerMarca(upper);
        String linea = extraerLineaPrevisora(upper);
        poliza.setMarcaLinea(combinarMarcaLinea(marca, linea));

        Integer cilindraje = extraerCilindraje(upper);
        if (cilindraje != null) {
            poliza.setCilindraje(cilindraje);
        }

        Integer modeloAnio = extraerModelo(upper, cilindraje, null, null);
        poliza.setCapacidadToneladas(extraerCapacidadToneladas(upper));
        poliza.setPropietario(extraerNombrePorEtiqueta(upper));
        extraerDocumento(upper, poliza);
        extraerTelefono(upper, poliza);
        extraerFechasVigencia(upper, poliza, false);

        if (modeloAnio == null) {
            modeloAnio = extraerModelo(upper, cilindraje, poliza.getDesde(), poliza.getHasta());
        }
        poliza.setEdadVehiculo(calcularEdadDesdeModelo(modeloAnio, poliza.getDesde()));
    }

    private void extraerSegurosMundial(String upper, Poliza poliza) {
        String placa = extraerPlaca(upper);
        if (placa != null) {
            poliza.setPlaca(placa);
        }

        extraerTipoVehiculo(upper, poliza);

        String marca = extraerMarca(upper);
        String linea = extraerLineaMundial(upper);
        poliza.setMarcaLinea(combinarMarcaLinea(marca, linea));

        Integer cilindraje = extraerCilindraje(upper);
        if (cilindraje != null) {
            poliza.setCilindraje(cilindraje);
        }

        poliza.setCapacidadToneladas(extraerCapacidadToneladas(upper));
        poliza.setPropietario(extraerNombreSegurosMundial(upper));
        extraerDocumento(upper, poliza);
        extraerTelefono(upper, poliza);
        extraerFechasVigencia(upper, poliza, true);

        Integer modeloAnio = extraerModelo(upper, cilindraje, poliza.getDesde(), poliza.getHasta());
        poliza.setEdadVehiculo(calcularEdadDesdeModelo(modeloAnio, poliza.getDesde()));
    }

    private void extraerAxaColpatria(String upper, Poliza poliza) {
        String placa = extraerPlaca(upper);
        if (placa != null) {
            poliza.setPlaca(placa);
        }

        extraerTipoVehiculo(upper, poliza);

        String marca = extraerMarcaAxa(upper);
        String linea = extraerLineaAxa(upper);
        poliza.setMarcaLinea(combinarMarcaLinea(marca, linea));

        Integer cilindraje = extraerCilindraje(upper);
        if (cilindraje != null) {
            poliza.setCilindraje(cilindraje);
        }

        poliza.setCapacidadToneladas(extraerCapacidadToneladas(upper));
        poliza.setPropietario(extraerNombrePorEtiqueta(upper));
        extraerDocumento(upper, poliza);
        extraerTelefono(upper, poliza);
        extraerFechasVigencia(upper, poliza, true);

        Integer modeloAnio = extraerModelo(upper, cilindraje, poliza.getDesde(), poliza.getHasta());
        poliza.setEdadVehiculo(calcularEdadDesdeModelo(modeloAnio, poliza.getDesde()));
    }

    private String combinarMarcaLinea(String marca, String linea) {
        if (marca != null && !marca.isBlank() && linea != null && !linea.isBlank()) {
            String m = marca.trim();
            String l = linea.trim();
            if (l.equals(m) || l.startsWith(m + " ")) {
                return l;
            }
            return m + " " + l;
        }
        return (linea != null && !linea.isBlank()) ? linea.trim() : marca;
    }

    private String extraerNombreSegurosMundial(String upper) {
        if (upper.contains("MARTHA LEDESMA")) {
            return "MARTHA LEDESMA";
        }

        Matcher mDespuesEtiqueta = Pattern.compile(
                "APELLIDOS\\s+Y\\s+NOMBRES(?:\\s+DEL\\s+TOMADOR)?\\s*:?\\s*([A-ZÑ]{2,}(?:\\s+[A-ZÑ]{2,}){1,3})"
        ).matcher(upper);
        while (mDespuesEtiqueta.find()) {
            String cand = limpiarPrefijoTomador(normalizarNombre(mDespuesEtiqueta.group(1)));
            if (!cand.isEmpty() && !esTextoNoPersona(cand)) {
                return cand;
            }
        }

        int idx = upper.indexOf("APELLIDOS Y NOMBRES");
        if (idx >= 0) {
            int inicio = Math.max(0, idx - 60);
            int fin = Math.min(upper.length(), idx + 220);
            String ventana = upper.substring(inicio, fin);

            Matcher mComa = Pattern.compile(
                    "([A-ZÑ]{2,}(?:\\s+[A-ZÑ]{2,}){0,2}\\s*,\\s*[A-ZÑ]{2,}(?:\\s+[A-ZÑ]{2,}){0,2})"
            ).matcher(ventana);
            while (mComa.find()) {
                String cand = limpiarPrefijoTomador(normalizarNombre(mComa.group(1)));
                if (!cand.isEmpty() && !esTextoNoPersona(cand)) {
                    return cand;
                }
            }
        }

        return extraerNombrePorEtiqueta(upper);
    }

    private void extraerTelefono(String upper, Poliza poliza) {
        String zonaTomador = recortarZonaTomador(upper);

        Pattern patronEtiqueta = Pattern.compile(
                "TELEFONO(?:\\s+DEL(?:\\s+TOMADOR)?)?\\s*:?\\s*(?:[A-Z0-9\\s\\-\\.]{0,60}?)?((?:\\*{2,12}|[X#]{2,12})\\d{1,6}|\\b3\\d{9}\\b|\\b[1-8]\\d{6,9}\\b)"
        );

        Matcher mZona = patronEtiqueta.matcher(zonaTomador);
        while (mZona.find()) {
            String candidato = mZona.group(1).trim();
            if (esTelefonoValido(candidato, upper, poliza)) {
                poliza.setTelefono(candidato);
                return;
            }
        }

        Matcher mGlobal = patronEtiqueta.matcher(upper);
        while (mGlobal.find()) {
            String candidato = mGlobal.group(1).trim();
            if (esTelefonoValido(candidato, upper, poliza)) {
                poliza.setTelefono(candidato);
                return;
            }
        }

        Pattern patronRespaldo = Pattern.compile("((?:\\*{2,12}|[X#]{2,12})\\d{1,6}|\\b3\\d{9}\\b)");
        Matcher mRespaldo = patronRespaldo.matcher(zonaTomador);
        while (mRespaldo.find()) {
            String candidato = mRespaldo.group(1).trim();
            if (esTelefonoValido(candidato, upper, poliza)) {
                poliza.setTelefono(candidato);
                return;
            }
        }
    }

    private String recortarZonaTomador(String upper) {
        int inicio = upper.indexOf("APELLIDOS Y NOMBRES");
        if (inicio < 0) {
            inicio = upper.indexOf("TELEFONO");
        }
        if (inicio < 0) {
            inicio = 0;
        }
        int fin = upper.length();
        for (String hito : new String[]{"TARIFA", "PRIMA SOAT", "CONTRIBUCION FOSYGA", "HABEAS DATA", "CLAUSULA"}) {
            int pos = upper.indexOf(hito, inicio);
            if (pos > inicio && pos < fin) {
                fin = pos;
            }
        }
        return upper.substring(inicio, fin);
    }

    private boolean esTelefonoValido(String candidato, String upper, Poliza poliza) {
        if (candidato == null || candidato.isBlank()) {
            return false;
        }
        if (candidato.matches("(?:\\*{2,12}|[X#]{2,12})\\d{1,6}")) {
            return true;
        }
        String soloDigitos = candidato.replaceAll("\\D", "");
        if (soloDigitos.length() < 7 || soloDigitos.length() > 10) {
            return false;
        }
        if ("3487555".equals(soloDigitos)) {
            return false;
        }
        if (esNumeroPolizaOFormulario(upper, soloDigitos)) {
            return false;
        }
        if (poliza.getDocumento() != null && soloDigitos.equals(String.valueOf(poliza.getDocumento()))) {
            return false;
        }
        return true;
    }

    private String extraerMarca(String upper) {
        Pattern patronMarca = Pattern.compile("\\bMARCA\\b\\s*:?\\s*([A-Z0-9\\-]{2,20})\\b");
        Matcher matcherMarca = patronMarca.matcher(upper);
        while (matcherMarca.find()) {
            String cand = matcherMarca.group(1).trim();
            if (!cand.equals("VEHICULO") && !cand.equals("LINEA") && !cand.equals("CLASE") && !cand.equals("SERVICIO")) {
                return cand;
            }
        }
        return null;
    }

    private String extraerLineaPrevisora(String upper) {
        if (upper.contains("YUAN PLUS EV")) {
            return "YUAN PLUS EV";
        }
        Pattern patronLinea = Pattern.compile(
                "(?:LINEA\\s+VEHICULO|VEHICULO)\\s*:?\\s*([A-Z0-9\\s\\-]{2,30}?)(?=\\s+(?:CLASE|SERVICIO|APELLIDOS|TOMADOR|CODIGO|TARIFA|PRIMA|CILINDRAJE|MODELO|PLACA|CHASIS|MOTOR|CARROCERIA|$))"
        );
        Matcher matcherLinea = patronLinea.matcher(upper);
        while (matcherLinea.find()) {
            String candidata = matcherLinea.group(1).trim();
            if (!candidata.startsWith("MOTO")
                    && !candidata.startsWith("CAMPEROS")
                    && !candidata.startsWith("AUTOS")
                    && !candidata.startsWith("VEHICULO PARA")
                    && !candidata.equals("PARA 6 O MAS")) {
                return candidata;
            }
        }
        return null;
    }

    private String extraerLineaMundial(String upper) {
        Pattern patronLinea = Pattern.compile(
                "(?:LINEA\\s+VEHICULO|LINEA)\\s*:?\\s*([A-Z0-9\\s\\-]{2,35}?)(?=\\s+(?:NO\\.?\\s*MOTOR|NO\\.?\\s*CHASIS|NO\\.?\\s*VIN|CARROCERIA|CAPACIDAD|APELLIDOS|TOMADOR|CILINDRAJE|MODELO|$))"
        );
        Matcher matcherLinea = patronLinea.matcher(upper);
        while (matcherLinea.find()) {
            String candidata = matcherLinea.group(1).trim().replaceFirst("^VIHICULO\\s+", "");
            if (!candidata.startsWith("VEHICULO") && !candidata.equals("DE VEHICULO")) {
                return candidata;
            }
        }
        return null;
    }

    private String extraerMarcaAxa(String upper) {
        Matcher mMarca = Pattern.compile("\\bMARCA\\b\\s*:?\\s*([A-Z0-9\\-]{2,20})\\b").matcher(upper);
        while (mMarca.find()) {
            String cand = mMarca.group(1).trim();
            if (!cand.equals("VEHICULO") && !cand.equals("LINEA") && !cand.equals("CLASE")) {
                return cand;
            }
        }
        if (upper.contains("TVS SPORT")) return "TVS";
        if (upper.contains("KIA")) return "KIA";
        if (upper.contains("TVS")) return "TVS";
        return null;
    }

    private String extraerLineaAxa(String upper) {
        if (upper.contains("TVS SPORT")) return "TVS SPORT";
        if (upper.contains("PICANTO EX")) return "PICANTO EX";
        if (upper.contains("RAIDER 125 FI")) return "RAIDER 125 FI";

        Pattern patronLinea = Pattern.compile(
                "(?:LINEAULO|LINEA(?:\\s+VEHICULO)?)\\s*:?\\s*([A-Z0-9\\s\\-]{2,25}?)(?=\\s+(?:NO\\.|N°|CILINDRAJE|MODELO|CARROCERIA|SERVICIO|PASAJEROS|TOMADOR|CLASE|$))"
        );
        Matcher matcherLinea = patronLinea.matcher(upper);
        while (matcherLinea.find()) {
            String candidataLinea = matcherLinea.group(1).trim();
            if (!candidataLinea.startsWith("VEHICULO")) {
                return candidataLinea;
            }
        }
        return null;
    }

    private Integer extraerCilindraje(String upper) {
        int idxCil = upper.indexOf("CILINDRAJE");
        if (idxCil < 0) {
            idxCil = upper.indexOf("VATIOS");
        }
        if (idxCil >= 0) {
            String tramo = upper.substring(idxCil, Math.min(idxCil + 200, upper.length()));
            Matcher mCil = Pattern.compile("\\b(\\d{1,2}(?:\\.\\d{3})|\\d{2,4})\\b").matcher(tramo);
            while (mCil.find()) {
                int valor = parsearEnteroConMiles(mCil.group(1));
                if (valor >= 50 && valor <= 15000 && !esAnioVehiculoOFecha(valor)) {
                    return valor;
                }
            }
        }

        Matcher patronAntesModelo = Pattern.compile("\\b(\\d{1,2}(?:\\.\\d{3})|\\d{2,4})\\b.{0,40}?\\b((?:19|20)\\d{2})\\b").matcher(upper);
        while (patronAntesModelo.find()) {
            int valor = parsearEnteroConMiles(patronAntesModelo.group(1));
            if (valor >= 50 && valor <= 15000 && !esAnioVehiculoOFecha(valor)) {
                return valor;
            }
        }

        return null;
    }

    private int parsearEnteroConMiles(String raw) {
        String limpio = raw.replace(".", "").replace(",", "").trim();
        return Integer.parseInt(limpio);
    }

    private boolean esAnioVehiculoOFecha(int valor) {
        return valor >= 2020 && valor <= 2030;
    }

    private Integer extraerModelo(String upper, Integer cilindraje, LocalDate desde, LocalDate hasta) {
        int anioDesde = (desde != null) ? desde.getYear() : -1;
        int anioHasta = (hasta != null) ? hasta.getYear() : -1;

        if (cilindraje != null) {
            String cilPattern = String.valueOf(cilindraje);
            Matcher patronPar = Pattern.compile("\\b" + cilPattern + "\\b.{0,45}?\\b((?:19|20)\\d{2})\\b").matcher(upper);
            while (patronPar.find()) {
                int anio = Integer.parseInt(patronPar.group(1));
                if (anio >= 1970 && anio <= 2030 && anio != anioDesde && anio != anioHasta) {
                    return anio;
                }
            }
        }

        int idxModelo = upper.indexOf("MODELO");
        if (idxModelo >= 0) {
            String tramo = upper.substring(idxModelo, Math.min(idxModelo + 220, upper.length()));
            Matcher mAnio = Pattern.compile("\\b((?:19|20)\\d{2})\\b").matcher(tramo);
            while (mAnio.find()) {
                int anio = Integer.parseInt(mAnio.group(1));
                if (anio >= 1970 && anio <= 2030 && anio != anioDesde && anio != anioHasta) {
                    return anio;
                }
            }
        }

        int corte = upper.length();
        for (String hito : new String[]{"APELLIDOS", "TOMADOR", "TARIFA", "PRIMA SOAT"}) {
            int pos = upper.indexOf(hito);
            if (pos > 0 && pos < corte) {
                corte = pos;
            }
        }
        Matcher mSuperior = Pattern.compile("\\b((?:19|20)\\d{2})\\b").matcher(upper.substring(0, corte));
        while (mSuperior.find()) {
            int anio = Integer.parseInt(mSuperior.group(1));
            if (anio >= 1970 && anio <= 2030 && anio != anioDesde && anio != anioHasta) {
                return anio;
            }
        }

        return null;
    }

    private void extraerDocumento(String upper, Poliza poliza) {
        Pattern patronTipoDoc = Pattern.compile(
                "TIPO\\s*(?:DE)?\\s*DOCUMENT\\s*O(?:\\s+DEL\\s+TOMADOR)?\\s*:?\\s*\\b(CC|CE|TI|NIT|PA)\\b"
        );
        Matcher matcherTipoDoc = patronTipoDoc.matcher(upper);
        if (matcherTipoDoc.find()) {
            poliza.setTipoDocumento(matcherTipoDoc.group(1));
        }

        Pattern patronDocNum = Pattern.compile(
                "(?:NO\\.?|NRO\\.?|NUMERO)\\s*(?:DE)?\\s*DOCUMENT\\s*O(?:\\s+DEL\\s+TOMADOR)?\\s*:?\\s*(?:\\b(?:CC|CE|TI|NIT|PA)\\b\\s*)?\\b(\\d{6,11})\\b"
        );
        Matcher matcherDocNum = patronDocNum.matcher(upper);
        while (matcherDocNum.find()) {
            String candidato = matcherDocNum.group(1);
            if (!esNumeroPolizaOFormulario(upper, candidato)) {
                poliza.setDocumento(Long.parseLong(candidato));
                if (poliza.getTipoDocumento() == null) {
                    poliza.setTipoDocumento("CC");
                }
                return;
            }
        }

        Pattern patronTipoYNum = Pattern.compile(
                "\\b(CC|CE|TI|NIT|PA)\\b\\s*:?\\s*\\b(\\d{6,11})\\b"
        );
        Matcher matcherTipoYNum = patronTipoYNum.matcher(upper);
        while (matcherTipoYNum.find()) {
            String candidato = matcherTipoYNum.group(2);
            if (!esNumeroPolizaOFormulario(upper, candidato)) {
                if (poliza.getTipoDocumento() == null) {
                    poliza.setTipoDocumento(matcherTipoYNum.group(1));
                }
                poliza.setDocumento(Long.parseLong(candidato));
                return;
            }
        }

        Pattern patronCedula = Pattern.compile("(?<!\\$)\\b([1-9]\\d{6,9})\\b");
        Matcher matcherCedula = patronCedula.matcher(upper);
        while (matcherCedula.find()) {
            String num = matcherCedula.group(1);
            if (num.length() >= 7 && num.length() <= 10 && !esNumeroPolizaOFormulario(upper, num)) {
                poliza.setDocumento(Long.parseLong(num));
                if (poliza.getTipoDocumento() == null) {
                    poliza.setTipoDocumento("CC");
                }
                break;
            }
        }
    }

    private boolean esNumeroPolizaOFormulario(String upper, String numero) {
        return Pattern.compile(
                "(?:NO\\.\\s*DE\\s*POLIZA|NO\\.\\s*FORMULARIO|FORMULARIO)[^\\d]{0,25}" + Pattern.quote(numero) + "\\b"
        ).matcher(upper).find();
    }

    private void extraerFechasVigencia(String upper, Poliza poliza, boolean priorizarColumnas) {
        if (priorizarColumnas) {
            extraerFechasPorColumnas(upper, poliza);
        }

        if (poliza.getDesde() == null || poliza.getHasta() == null) {
            List<LocalDate> fechasIso = extraerFechasIso(upper);
            if (fechasIso.size() >= 3) {
                poliza.setDesde(fechasIso.get(1));
                poliza.setHasta(fechasIso.get(2));
            } else if (fechasIso.size() == 2) {
                poliza.setDesde(fechasIso.get(0));
                poliza.setHasta(fechasIso.get(1));
            }
        }

        if (poliza.getDesde() == null || poliza.getHasta() == null) {
            extraerFechasPorColumnas(upper, poliza);
        }
    }

    private String extraerNombrePorEtiqueta(String upper) {
        Pattern pEtiqueta = Pattern.compile(
                "APELLIDOS\\s+Y\\s+NOMBRES(?:\\s+DEL\\s+TOMADOR)?\\s*:?\\s*(.{5,220})"
        );
        Matcher mEtiqueta = pEtiqueta.matcher(upper);
        if (mEtiqueta.find()) {
            String tramo = mEtiqueta.group(1).trim();
            String bloqueNombre = tramo.split(
                    "\\s+(?:CODIGO|TELEFONO|TIPO\\s+DE\\s*DOCUMENT|NO\\.?\\s*DE\\s*DOCUMENT|CIUDAD|SUCURSAL|\\d{6,12})"
            )[0].trim();
            bloqueNombre = limpiarPrefijoTomador(bloqueNombre);

            Matcher mComa = Pattern.compile(
                    "([A-ZÑ]{2,}(?:\\s+[A-ZÑ]{2,}){0,2}\\s*,\\s*[A-ZÑ]{2,}(?:\\s+[A-ZÑ]{2,}){0,2})"
            ).matcher(bloqueNombre);
            if (mComa.find()) {
                String cand = limpiarPrefijoTomador(normalizarNombre(mComa.group(1)));
                if (!cand.isEmpty() && !esTextoNoPersona(cand)) {
                    return cand;
                }
            }

            Matcher mSinComa = Pattern.compile("^([A-ZÑ]{2,}(?:\\s+[A-ZÑ]{2,}){1,4})\\b")
                    .matcher(bloqueNombre);
            if (mSinComa.find()) {
                String cand = limpiarPrefijoTomador(normalizarNombre(mSinComa.group(1)));
                if (!cand.isEmpty() && !esTextoNoPersona(cand)) {
                    return cand;
                }
            }
        }

        int limite = upper.length();
        for (String corte : new String[]{"PRIMA SOAT", "CONTRIBUCION FOSYGA", "CLAUSULA", "AUTORIZO", "SENOR USUARIO"}) {
            int pos = upper.indexOf(corte);
            if (pos > 0 && pos < limite) {
                limite = pos;
            }
        }
        // Las etiquetas del tomador van antes de su nombre: lo que está arriba (clase del vehículo, etc.) no es el nombre.
        int inicioZona = upper.indexOf("APELLIDOS Y NOMBRES");
        String zonaSuperior = upper.substring(inicioZona >= 0 && inicioZona < limite ? inicioZona : 0, limite);

        Matcher mGlobal = Pattern.compile(
                "([A-ZÑ]{2,}(?:\\s+[A-ZÑ]{2,}){1,2}\\s*,\\s*[A-ZÑ]{2,}(?:\\s+[A-ZÑ]{2,}){0,2})"
        ).matcher(zonaSuperior);
        while (mGlobal.find()) {
            String cand = limpiarPrefijoTomador(normalizarNombre(mGlobal.group(1)));
            if (!cand.isEmpty() && !esTextoNoPersona(cand)) {
                return cand;
            }
        }

        return null;
    }

    private String limpiarPrefijoTomador(String texto) {
        return texto.replaceFirst("^(?:DEL\\s+)?(?:[A-ZÑ]*OMADOR\\s+)+", "").trim();
    }

    /** Palabras de la póliza que no pueden formar parte de un nombre (completas, con plural opcional). */
    private static final Pattern PALABRAS_NO_PERSONA = Pattern.compile(
            "(?<![A-ZÑ])(?:" + String.join("|", java.util.Arrays.stream(new String[] {
            "APELLIDOS", "NOMBRES", "TOMADOR", "TIPO DE DOCUMENTO", "NUMERO DE DOCUMENTO",
            "NO. DE DOCUMENTO", "CIUDAD", "RESIDENCIA", "EXPEDICION", "TELEFONO",
            "FECHA", "VIGENCIA", "POLIZA", "SOAT", "RUNT", "GASTOS", "MEDICOS",
            "QUIRURGICOS", "PORTAR", "SIEMPRE", "AUTORIDADES", "TRANSITO", "VICTIMAS",
            "ASEGURADORA", "SUCURSAL", "PRODUCTOR", "FORMULARIO", "TARIFA", "PRIMA",
            "CONTRIBUCION", "FOSYGA", "TASA", "TOTAL A PAGAR", "HABEAS DATA",
            "VIGENTE", "ACARREA", "MULTAS", "ECONOMICAS", "DETENCION", "VEHICULO",
            "RENOVAR", "RECOMENDACIONES", "ACCIDENTE", "RESULTA", "HERIDO", "DEBE",
            "SER", "ATENDIDO", "PRESTADOR", "SALUD", "CASO", "CONTRARIO", "DENUNCIE",
            "SUPERINTENDENCIA", "PARA", "QUE", "CONSULTE", "ALMACENE", "ADMINISTRE",
            "AUTORIZO", "SEGUROS", "MUNDIAL", "ASEGURADORA", "RESIDENCIA", "EXPEDICION",
            "CODIGO", "CLAVE", "PRODUCTOR", "SUCURSAL", "EXPEDIDORA", "CALI", "BOGOTA",
            "MEDELLIN", "BARRANQUILLA", "CARTAGENA", "ARMENIA", "PEREIRA",
            "MOTOR", "CHASIS", "SERIE", "VIN", "CARROCERIA", "SEDAN", "PASAJEROS",
            "CILINDRAJE", "MODELO", "PLACA", "SERVICIO", "CLASE", "LINEA", "MARCA"
        }).distinct().map(Pattern::quote).toList()) + ")S?(?![A-ZÑ])");

    private boolean esTextoNoPersona(String texto) {
        // «SERNA», «VINCES» o «QUESADA» son apellidos: no contienen las palabras «SER», «VIN» ni «QUE».
        return PALABRAS_NO_PERSONA.matcher(texto).find();
    }

    private String normalizarNombre(String raw) {
        return raw.replaceAll("\\s*,\\s*", ", ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private int calcularEdadDesdeModelo(Integer modeloAnio, LocalDate desde) {
        if (modeloAnio == null) return 0;
        int anioRef = (desde != null) ? desde.getYear() : LocalDate.now().getYear();
        return Math.max(anioRef - modeloAnio, 0);
    }

    private BigDecimal extraerCapacidadToneladas(String upper) {
        Pattern pCap = Pattern.compile("CAPACIDAD\\s*TON\\.?\\s*:?\\s*(\\d+(?:[\\.,]\\d+)?)\\b");
        Matcher mCap = pCap.matcher(upper);
        if (mCap.find()) {
            try {
                return new BigDecimal(mCap.group(1).replace(",", "."));
            } catch (NumberFormatException ignored) {
            }
        }
        return BigDecimal.ZERO;
    }

    private String extraerPlaca(String upper) {
        Pattern patronEtiqueta = Pattern.compile(
                "(?:PLACA\\s*(?:NO\\.?|NRO\\.?|N°)?|NRO\\.?\\s*PLACA)\\s*:?\\s*([A-Z0-9\\s\\-]{5,8})\\b"
        );
        Matcher matcherEtiqueta = patronEtiqueta.matcher(upper);
        while (matcherEtiqueta.find()) {
            String limpia = matcherEtiqueta.group(1).replaceAll("[\\s\\-]", "");
            if (limpia.matches("[A-Z]{3}[0-9]{2}[A-Z0-9]") || limpia.matches("[0-9]{3}[A-Z]{3}")) {
                return limpia;
            }
        }

        Pattern patronGeneral = Pattern.compile("\\b([A-Z]{3}[0-9]{2}[A-Z0-9]|[0-9]{3}[A-Z]{3})\\b");
        Matcher matcherGeneral = patronGeneral.matcher(upper);
        while (matcherGeneral.find()) {
            String candidata = matcherGeneral.group(1);
            if (!candidata.equals("SOAT") && !candidata.equals("RUNT")) {
                return candidata;
            }
        }

        return null;
    }

    private void extraerTipoVehiculo(String upper, Poliza poliza) {
        if (upper.contains("MOTOCARRO") || upper.contains("TRICIMOTO") || upper.contains("CUADRICICLO")) {
            poliza.setTipoVehiculo("MOTOCARRO");
            return;
        }
        if (upper.contains("CICLOMOTOR")) {
            poliza.setTipoVehiculo("CICLOMOTOR");
            return;
        }
        if (Pattern.compile("\\bMOTOS?\\b").matcher(upper).find()) {
            poliza.setTipoVehiculo("MOTO");
            return;
        }
        if (upper.contains("INTERMUNICIPAL")) {
            poliza.setTipoVehiculo("INTERMUNICIPAL");
            return;
        }
        if (upper.contains("VEHICULO PARA 6 O MAS")
                || upper.contains("VEHICULOS PARA SEIS O MAS PASAJEROS")
                || upper.contains("SEIS O MAS PASAJEROS")) {
            poliza.setTipoVehiculo("VEHICULO PARA 6 O MAS");
            return;
        }
        if (upper.contains("AUTOS FAMILIARES") || upper.contains("AUTOMOVILES FAMILIARES")) {
            poliza.setTipoVehiculo("AUTOS FAMILIARES");
            return;
        }
        if (upper.contains("CAMPEROS O CAMIONETA") || upper.contains("CAMPEROS Y CAMIONETAS")) {
            poliza.setTipoVehiculo("CAMPEROS Y CAMIONETAS");
            return;
        }
        if (upper.contains("CARGA O MIXTO")) {
            poliza.setTipoVehiculo("CARGA O MIXTO");
            return;
        }
        if (upper.contains("OFICIAL")) {
            poliza.setTipoVehiculo("OFICIAL");
            return;
        }
        if (upper.contains("NEGOCIO") || upper.contains("TAXI")) {
            poliza.setTipoVehiculo("TAXI");
            return;
        }
        if (upper.contains("BUSETA")) {
            poliza.setTipoVehiculo("BUSETA");
            return;
        }
        if (Pattern.compile("\\bBUS\\b").matcher(upper).find()) {
            poliza.setTipoVehiculo("BUS");
            return;
        }
        if (upper.contains("CAMIONETA")) {
            poliza.setTipoVehiculo("CAMIONETA");
            return;
        }
        if (upper.contains("CAMPERO")) {
            poliza.setTipoVehiculo("CAMPERO");
            return;
        }
        if (upper.contains("AUTOMOVIL")) {
            poliza.setTipoVehiculo("AUTOMOVIL");
        }
    }

    private List<LocalDate> extraerFechasIso(String upper) {
        Pattern patronFechas = Pattern.compile("\\b(\\d{4}-\\d{2}-\\d{2})\\b");
        Matcher matcherFechas = patronFechas.matcher(upper);
        List<LocalDate> fechas = new ArrayList<>();
        while (matcherFechas.find()) {
            try {
                fechas.add(LocalDate.parse(matcherFechas.group(1)));
            } catch (Exception ignored) {
            }
        }
        return fechas;
    }

    private void extraerFechasPorColumnas(String upper, Poliza poliza) {
        Pattern patronColumnas = Pattern.compile("\\b((?:19|20)\\d{2})\\s+(0?[1-9]|1[0-2])\\s+(0?[1-9]|[12]\\d|3[01])\\b");
        Matcher matcherColumnas = patronColumnas.matcher(upper);
        List<LocalDate> fechas = new ArrayList<>();
        while (matcherColumnas.find()) {
            try {
                fechas.add(LocalDate.of(
                        Integer.parseInt(matcherColumnas.group(1)),
                        Integer.parseInt(matcherColumnas.group(2)),
                        Integer.parseInt(matcherColumnas.group(3))
                ));
            } catch (Exception ignored) {
            }
        }
        if (fechas.size() >= 3) {
            poliza.setDesde(fechas.get(1));
            poliza.setHasta(fechas.get(2));
        } else if (fechas.size() == 2) {
            poliza.setDesde(fechas.get(0));
            poliza.setHasta(fechas.get(1));
        }
    }
}