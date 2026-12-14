package com.redcell.soat;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import com.redcell.soat.entity.Poliza;
import com.redcell.soat.services.CalculadoraSoatService;
import com.redcell.soat.services.PdfExtractorService;

/**
 * Lectura de los datos de la póliza en los tres formatos reales (Mundial sin etiquetas, AXA con columnas
 * que se pisan y Previsora). Los datos son inventados; la forma del texto es la de los PDF de verdad.
 */
class PdfExtractorFilasTest {

    final PdfExtractorService extractor = new PdfExtractorService();
    final CalculadoraSoatService calculadora = new CalculadoraSoatService();

    // ---------- Seguros Mundial: el PDF solo trae los valores, no las etiquetas ----------

    static final String MUNDIAL_EN_ORDEN = """
            99800001
            ABC12D MOTOCICLETA PARTICULAR 124
            2026 11 30 2026 12 1 2027 11 30
            2017
            2
            HONDA
            CB125F
            SIN CARROCERIA
            TESTM0000000000001 TESTCHASIS00000001 TESTCHASIS00000001 0,00
            PEREZ GOMEZ ANA MARIA 3001234567 CC 1010101010 CIRCASIA
            14 13158
            99800001 -\s
            618900001
            11001
            12 $ 224,300 $ 116,600 $ 2,400
            $ 343,300
            1317
            Digitally signed by COMPAÑIA
            MUNDIAL DE SEGUROS S.A.
            Date: 2026.11.30 17:44:16 -05:00
            """;

    // Ordenado por posición, el texto sale revuelto y el cilindraje parece el año de la fecha.
    static final String MUNDIAL_POR_POSICION = """
            2026 11 30 2026 12 1 2027 11 30
            99800001 - ABC12D MOTOCICLETA PARTICULAR 124 2017
            618900001
            HONDA
            2 SIN CARROCERIA
            CB125F
            TESTM0000000000001 TESTCHASIS00000001 TESTCHASIS00000001 0,00
            PEREZ GOMEZ ANA MARIA 3001234567 CC 1010101010 CIRCASIA
            1317 14 13158 99800001 11001
            12 $ 224,300 $ 116,600 $ 2,400
            $ 343,300
            Digitally signed by COMPAÑIA
            MUNDIAL DE SEGUROS S.A.
            """;

    @Test
    void mundialSinEtiquetasLeeTipoMarcaCilindrajePropietarioYPrecio() {
        Poliza p = extractor.analizarTextos(MUNDIAL_POR_POSICION, MUNDIAL_EN_ORDEN);

        assertThat(p.getAseguradora()).isEqualTo("SEGUROS MUNDIAL");
        assertThat(p.getPlaca()).isEqualTo("ABC12D");
        assertThat(p.getTipoVehiculo()).isEqualTo("MOTO");
        assertThat(p.getMarcaLinea()).isEqualTo("HONDA CB125F");
        assertThat(p.getCilindraje()).isEqualTo(124);
        assertThat(p.getEdadVehiculo()).isEqualTo(9);
        assertThat(p.getPropietario()).isEqualTo("PEREZ GOMEZ ANA MARIA");
        assertThat(p.getTipoDocumento()).isEqualTo("CC");
        assertThat(p.getDocumento()).isEqualTo(1010101010L);
        assertThat(p.getTelefono()).isEqualTo("3001234567");
        assertThat(p.getCapacidadToneladas()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(p.getDesde()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(p.getHasta()).isEqualTo(LocalDate.of(2027, 11, 30));
        // Con tipo y cilindraje bien leídos, el precio es el impreso en la póliza (antes daba $0).
        assertThat(calculadora.calcularTotalPagar(p)).isEqualByComparingTo("343300");
    }

    // ---------- AXA Colpatria: la clase, el servicio y el cilindraje se pisan al ordenar por posición ----------

    static final String AXA_EN_ORDEN = """
            SOAT
            ASEGURADORA
            APELLIDOS Y NOMBRES DEL TOMADOR TELÉFONO DEL TOMADOR
            CLASE DE VEHÍCULO SERVICIO CILINDRAJE/VATIOS MODELO
            www.axacolpatria.co
            HASTA
            3660000001 TST45A AUTOS DE NEGOCIOS, TAXIS Y MICROBUSES URBANOSPUBLICO 1197 2026
            5
            HYUNDAI
            NEW GRAND I10
            TESTM000002 TESTCHASIS00000002 TESTCHASIS00000002 0
            RIOS CASTRO, LUIS ALBERTO 3009876543 CC 79000111 ARMENIA
            1306 26 10000001 3660000001 MANIZALES
            771 $183.900,00 $95.600,00 $2.400,00
            263,13¹
            180
            750
            8,77
            $281.900,00
            2026 12 1 2026 12 2 2027 12 1
            701,68²
            """;

    static final String AXA_POR_POSICION = """
            No. DE PÓLIZA. PLACA No. CLASE DE VEHÍCULO SERVICIO CILINDRAJE/VATIOS MODELO
            3660000001 TST45A AUTOS DE NEGOCIOS, TAXPIUSBYL IMCIOCROBUSES URBANO11S97 2026
            PASAJEROS MARCA HYUNDAI CARROCERÍA
            5 LÍNEA
            VEHÍCULO NEW GRAND I10
            APELLIDOS Y NOMBRES DEL TOMADOR TELÉFONO DEL TOMADOR TIPO DE DOCUMENTO No.DE DOCUMENTO CIUDAD RESIDENCIA TOMADOR
            DEL TOMADOR DEL TOMADOR
            RIOS CASTRO, LUIS ALBERTO 3009876543 CC 79000111 ARMENIA
            2026 12 1 LAS 00 LAS 23:59
            HORAS 2026 12 2 HORAS 2027 12 1
            AXA COLPATRIA www.axacolpatria.co
            """;

    @Test
    void axaConColumnasQueSePisanLeePropietarioYCilindrajeReales() {
        Poliza p = extractor.analizarTextos(AXA_POR_POSICION, AXA_EN_ORDEN);

        assertThat(p.getAseguradora()).isEqualTo("AXA COLPATRIA");
        assertThat(p.getTipoVehiculo()).isEqualTo("TAXI");
        assertThat(p.getCilindraje()).isEqualTo(1197);
        assertThat(p.getPropietario()).isEqualTo("RIOS CASTRO, LUIS ALBERTO");
        assertThat(p.getMarcaLinea()).isEqualTo("HYUNDAI NEW GRAND I10");
        assertThat(p.getEdadVehiculo()).isZero();
        assertThat(p.getDocumento()).isEqualTo(79000111L);
        assertThat(p.getTelefono()).isEqualTo("3009876543");
        assertThat(calculadora.calcularTotalPagar(p)).isEqualByComparingTo("281900");
    }

    // ---------- AXA con el diseño nuevo: los años, los meses y los días se dibujan por separado ----------

    private static final String FECHAS_POR_FILA_AXA = "2026 12 1 2026 12 2 2027 12 1";

    /** El texto por posición sin ninguna fecha: el caso en que el método por etiquetas no logra leer la vigencia. */
    private static final String AXA_POR_POSICION_SIN_FECHAS = AXA_POR_POSICION.replace(
            "2026 12 1 LAS 00 LAS 23:59\nHORAS 2026 12 2 HORAS 2027 12 1", "LAS 00 LAS 23:59\nHORAS HORAS");

    @Test
    void axaConFechasPorColumnasLeeLaVigenciaQueElOrdenPorPosicionMezcla() {
        // Expedición 2026-11-30, desde 2026-12-01, hasta 2027-11-30: años, meses y días llegan en tres tandas.
        String enOrden = AXA_EN_ORDEN.replace(FECHAS_POR_FILA_AXA, "2026 2026 202711 12 1130 01 30");
        String porPosicion = AXA_POR_POSICION.replace(
                "2026 12 1 LAS 00 LAS 23:59\nHORAS 2026 12 2 HORAS 2027 12 1",
                "04 HORAS 23:59:59\n2026 11 2026 12 01 11 30\nDEL HORAS 2027");

        Poliza p = extractor.analizarTextos(porPosicion, enOrden);

        assertThat(p.getDesde()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(p.getHasta()).isEqualTo(LocalDate.of(2027, 11, 30));
        assertThat(p.getEdadVehiculo()).isZero();
    }

    @Test
    void siElOrdenPorPosicionNoTrajoFechasSeUsaLaFilaDeFechasDelTextoEnOrden() {
        Poliza p = extractor.analizarTextos(AXA_POR_POSICION_SIN_FECHAS, AXA_EN_ORDEN);

        assertThat(p.getDesde()).isEqualTo(LocalDate.of(2026, 12, 2));
        assertThat(p.getHasta()).isEqualTo(LocalDate.of(2027, 12, 1));
    }

    @Test
    void unSoatCompradoConMesesDeAnticipacionConservaSuVigencia() {
        // Expedición 2026-03-10, pero la vigencia empieza el 2026-06-01 y termina el 2027-05-31.
        String enOrden = AXA_EN_ORDEN.replace(FECHAS_POR_FILA_AXA, "2026 2026 202703 06 0510 01 31");

        Poliza p = extractor.analizarTextos(AXA_POR_POSICION_SIN_FECHAS, enOrden);

        assertThat(p.getDesde()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(p.getHasta()).isEqualTo(LocalDate.of(2027, 5, 31));
    }

    @Test
    void unaVigenciaQueNoTieneSentidoSeDejaVaciaEnLugarDeEquivocarla() {
        // El «hasta» quedaría antes del «desde»: mejor sin fechas que con fechas falsas.
        String enOrden = AXA_EN_ORDEN.replace(FECHAS_POR_FILA_AXA, "2026 2026 202511 12 1130 01 30");

        Poliza p = extractor.analizarTextos(AXA_POR_POSICION_SIN_FECHAS, enOrden);

        assertThat(p.getDesde()).isNull();
        assertThat(p.getHasta()).isNull();
    }

    @Test
    void unaVigenciaQueEmpiezaAntesDeLaExpedicionSeDescartaPorqueLasColumnasEstanCambiadas() {
        // Expedición 2026-12-05 y «desde» 2026-12-04: no puede ser, mejor no inventar las fechas.
        String enOrden = AXA_EN_ORDEN.replace(FECHAS_POR_FILA_AXA, "2026 2026 202712 12 1205 04 04");

        Poliza p = extractor.analizarTextos(AXA_POR_POSICION_SIN_FECHAS, enOrden);

        assertThat(p.getDesde()).isNull();
        assertThat(p.getHasta()).isNull();
    }

    @Test
    void axaConUnPdfQueDibujaLasFechasPorColumnasYUnaCapacidadDeCientos() throws Exception {
        PDType1Font fuente = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        byte[] pdf;
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage pagina = new PDPage();
            d.addPage(pagina);
            try (PDPageContentStream c = new PDPageContentStream(d, pagina)) {
                c.setFont(fuente, 8);
                texto(c, 20, 780, "AXA COLPATRIA  www.axacolpatria.co");
                texto(c, 70, 760, "FECHA DE EXPEDICIÓN");
                texto(c, 125, 760, "VIGENCIA");
                texto(c, 70, 750, "AÑO");
                texto(c, 88, 750, "MES");
                texto(c, 102, 750, "DIA");
                // Se dibujan los tres años, luego los tres meses y luego los tres días (expedición, desde, hasta).
                float y = 740;
                texto(c, 70, y, "2026");
                texto(c, 148, y, "2026");
                texto(c, 224, y, "2027");
                texto(c, 88, y, "03");
                texto(c, 166, y, "03");
                texto(c, 242, y, "03");
                texto(c, 102, y, "18");
                texto(c, 180, y, "19");
                texto(c, 257, y, "18");

                y = 700;
                texto(c, 20, y, "3660000002");
                texto(c, 80, y, "TST46B");
                texto(c, 150, y, "VEH.PARTICULARES 6 O MAS");
                texto(c, 300, y, "Particular");
                texto(c, 402, y, "2755");
                texto(c, 472, y, "2024");
                texto(c, 20, y - 20, "7");
                texto(c, 60, y - 20, "TOYOTA");
                texto(c, 60, y - 32, "FORTUNER WAGON");
                texto(c, 20, y - 60, "TESTM000003 TESTCHASIS00000003 TESTCHASIS00000003 615");
                texto(c, 20, y - 80, "RIOS CASTRO, LUIS ALBERTO 3009876543 CC 79000111 ARMENIA");
                texto(c, 20, y - 100, "1306 26 10000002 3660000002 CALI");
                texto(c, 20, y - 120, "621 $700.600,00 $364.300,00 $2.400,00");
                texto(c, 20, y - 140, "$1.067.300,00");
            }
            d.save(out);
            pdf = out.toByteArray();
        }

        Poliza p = extractor.extraerDatosPdf(pdf);

        assertThat(p.getDesde()).isEqualTo(LocalDate.of(2026, 3, 19));
        assertThat(p.getHasta()).isEqualTo(LocalDate.of(2027, 3, 18));
        assertThat(p.getCapacidadToneladas()).isEqualByComparingTo("615");
        assertThat(p.getCilindraje()).isEqualTo(2755);
        assertThat(p.getEdadVehiculo()).isEqualTo(2);
        assertThat(p.getPropietario()).isEqualTo("RIOS CASTRO, LUIS ALBERTO");
        assertThat(calculadora.calcularTotalPagar(p)).isEqualByComparingTo("1067300");
    }

    @Test
    void unApellidoQueContieneUnaPalabraDeEtiquetaNoSeRechaza() {
        // «SERNA» contiene «SER»; antes se descartaba como si fuera texto de la póliza y el propietario quedaba vacío.
        String enOrden = AXA_EN_ORDEN.replace("RIOS CASTRO, LUIS ALBERTO", "TORRES SERNA, MARIA ELENA");
        String porPosicion = AXA_POR_POSICION.replace("RIOS CASTRO, LUIS ALBERTO", "TORRES SERNA, MARIA ELENA");

        assertThat(extractor.analizarTextos(porPosicion, enOrden).getPropietario())
                .isEqualTo("TORRES SERNA, MARIA ELENA");
        // Y también sin la lectura por filas (método por etiquetas).
        assertThat(extractor.analizarTextos(porPosicion, "").getPropietario())
                .isEqualTo("TORRES SERNA, MARIA ELENA");
    }

    @Test
    void unaLineaQueEsSoloUnNumeroNoSeTomaPorPasajeros() {
        // Peugeot 206, Mazda 3: la línea es un número y va después de la marca.
        String enOrden = AXA_EN_ORDEN.replace("HYUNDAI\nNEW GRAND I10", "PEUGEOT\n206");

        assertThat(extractor.analizarTextos(AXA_POR_POSICION, enOrden).getMarcaLinea()).isEqualTo("PEUGEOT 206");
    }

    @Test
    void conservaLasEnesYLasTildesDelNombre() {
        String enOrden = AXA_EN_ORDEN.replace("RIOS CASTRO, LUIS ALBERTO", "MUÑOZ PEÑA, JOSÉ");

        assertThat(extractor.analizarTextos(AXA_POR_POSICION, enOrden).getPropietario())
                .isEqualTo("MUÑOZ PEÑA, JOSÉ");
    }

    // ---------- Previsora: etiqueta y valor en líneas separadas ----------

    static final String PREVISORA_EN_ORDEN = """
            FECHA DE EXPEDICIÓN
            2026-11-27
            VIGENCIA
            2026-11-30
            2027-11-29
            No. DE PÓLIZA.
            3300000000000001
            PLACA No.
            QRS789
            CLASE VEHÍCULO
            VEHICULO PARA 6 O MAS PASAJEROS
            SERVICIO
            PARTICULAR
            CILINDRAJ E /VAT IOS
            4.500
            MODELO
            1994
            PASAJ EROS
            8
            MARCA TOYOTA
            LÍNEA
            VEHICULO SAMURAI
            CARROCERÍA
            STATION WAGON
            """;

    static final String PREVISORA_POR_POSICION = """
            FECHA DE EXPEDICIÓN VIGENCIA
            2026-11-27
            DEL 2026-11-30 HO RAS DEL 2027-11-29
            No. DE PÓLIZA . PLACA No. CLASE VEHÍCULO SERVICIO CILINDRAJ E /VAT IOS MODELO
            3300000000000001 QRS789 VEHICULO PARA 6 O MAS PASAJEPRAORSTICULAR 4.500 1994
            PASAJ EROS MARCA TOYOTA CARROCERÍA
            8 LÍNEA
            VEHICULO SAMURAI STATION WAGON
            APELLIDOS Y NOMBRES DEL T OMADOR T ELÉFONO DEL T OMADOR T IPO DE DOCUMENT O No. DE DOCUMENT O
            GUZMAN ROJAS, CARLOS ANDRES *******123 CC 4000002 ARMENIA
            LA PREVISORA S.A.
            """;

    @Test
    void previsoraTomaMarcaYLineaDelTextoEtiquetado() {
        Poliza p = extractor.analizarTextos(PREVISORA_POR_POSICION, PREVISORA_EN_ORDEN);

        assertThat(p.getAseguradora()).isEqualTo("LA PREVISORA S.A.");
        assertThat(p.getMarcaLinea()).isEqualTo("TOYOTA SAMURAI");
        assertThat(p.getCilindraje()).isEqualTo(4500);
        assertThat(p.getPropietario()).isEqualTo("GUZMAN ROJAS, CARLOS ANDRES");
        assertThat(p.getTelefono()).isEqualTo("*******123");
    }

    @Test
    void unTextoSinElBloqueDeValoresSigueConElMetodoAnterior() {
        String simple = "LA PREVISORA S.A. PLACA ABC12D MOTO CILINDRAJE 125 MODELO 2022";

        Poliza p = extractor.analizarTextos(simple, simple);

        assertThat(p.getPlaca()).isEqualTo("ABC12D");
        assertThat(p.getTipoVehiculo()).isEqualTo("MOTO");
        assertThat(p.getCilindraje()).isEqualTo(125);
    }

    @Test
    void unaClaseSinTarifaConocidaSeGuardaTalCualEnLugarDeQuedarVacia() {
        String enOrden = MUNDIAL_EN_ORDEN.replace("MOTOCICLETA", "VEHICULO EXOTICO");

        assertThat(extractor.analizarTextos(MUNDIAL_POR_POSICION, enOrden).getTipoVehiculo())
                .isEqualTo("VEHICULO EXOTICO");
    }

    // ---------- Con un PDF de verdad: las columnas se pisan igual que en el SOAT de AXA ----------

    @Test
    void axaConUnPdfCuyaClaseInvadeLasColumnasVecinas() throws Exception {
        PDType1Font fuente = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        byte[] pdf;
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage pagina = new PDPage();
            d.addPage(pagina);
            try (PDPageContentStream c = new PDPageContentStream(d, pagina)) {
                c.setFont(fuente, 8);
                texto(c, 20, 760, "AXA COLPATRIA  www.axacolpatria.co");
                float y = 700;
                String clase = "AUTOS DE NEGOCIOS, TAXIS Y MICROBUSES URBANOS";
                float finClase = 150 + fuente.getStringWidth(clase) / 1000 * 8;
                texto(c, 20, y, "3660000001");
                texto(c, 80, y, "TST45A");
                texto(c, 150, y, clase);
                texto(c, finClase - 28, y, "PUBLICO"); // el servicio queda encima del final de la clase
                texto(c, finClase + 30, y, "1197");
                texto(c, finClase + 60, y, "2026");
                texto(c, 20, y - 20, "5");
                texto(c, 60, y - 20, "HYUNDAI");
                texto(c, 60, y - 32, "NEW GRAND I10");
                texto(c, 20, y - 60, "TESTM000002 TESTCHASIS00000002 TESTCHASIS00000002 0");
                texto(c, 20, y - 80, "RIOS CASTRO, LUIS ALBERTO 3009876543 CC 79000111 ARMENIA");
                texto(c, 20, y - 100, "1306 26 10000001 3660000001 MANIZALES");
                texto(c, 20, y - 120, "771 $183.900,00 $95.600,00 $2.400,00");
                texto(c, 20, y - 140, "$281.900,00");
                texto(c, 20, y - 160, "2026 12 1 2026 12 2 2027 12 1");
            }
            d.save(out);
            pdf = out.toByteArray();
        }

        Poliza p = extractor.extraerDatosPdf(pdf);

        assertThat(p.getAseguradora()).isEqualTo("AXA COLPATRIA");
        assertThat(p.getPlaca()).isEqualTo("TST45A");
        assertThat(p.getTipoVehiculo()).isEqualTo("TAXI");
        assertThat(p.getCilindraje()).isEqualTo(1197);
        assertThat(p.getPropietario()).isEqualTo("RIOS CASTRO, LUIS ALBERTO");
        assertThat(p.getMarcaLinea()).isEqualTo("HYUNDAI NEW GRAND I10");
        assertThat(p.getDesde()).isEqualTo(LocalDate.of(2026, 12, 2));
        assertThat(calculadora.calcularTotalPagar(p)).isEqualByComparingTo("281900");
    }

    private static void texto(PDPageContentStream c, float x, float y, String s) throws IOException {
        c.beginText();
        c.newLineAtOffset(x, y);
        c.showText(s);
        c.endText();
    }
}
