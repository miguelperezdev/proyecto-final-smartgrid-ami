package co.edu.icesi.ami.distribuida.contrato;

import co.edu.icesi.ami.contrato.AlarmaDto;
import co.edu.icesi.ami.contrato.CircuitoDto;
import co.edu.icesi.ami.contrato.Datagrama;
import co.edu.icesi.ami.contrato.FilaBalance;
import co.edu.icesi.ami.contrato.MedidorDto;
import co.edu.icesi.ami.contrato.Topologia;
import co.edu.icesi.ami.contrato.TransformadorDto;
import co.edu.icesi.ami.distribuida.dominio.Alarma;
import co.edu.icesi.ami.distribuida.dominio.BalanceCircuito;
import co.edu.icesi.ami.distribuida.dominio.BalanceMensual;
import co.edu.icesi.ami.distribuida.dominio.Circuito;
import co.edu.icesi.ami.distribuida.dominio.Clasificacion;
import co.edu.icesi.ami.distribuida.dominio.CodigoEvento;
import co.edu.icesi.ami.distribuida.dominio.EstadoAlarma;
import co.edu.icesi.ami.distribuida.dominio.EstadoOperativo;
import co.edu.icesi.ami.distribuida.dominio.EstadoTransformador;
import co.edu.icesi.ami.distribuida.dominio.Lectura;
import co.edu.icesi.ami.distribuida.dominio.Medidor;
import co.edu.icesi.ami.distribuida.dominio.Transformador;
import co.edu.icesi.ami.distribuida.topologia.CatalogoTopologia;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Adapter entre las estructuras de Slice (DTO que viajan por Ice) y el dominio.
 * Es la unica clase que conoce los dos mundos; el resto del codigo usa el dominio.
 */
public final class Convertidores {

    private Convertidores() {
    }

    // ------------------------------------------------------------------ eventos

    public static CodigoEvento aDominio(co.edu.icesi.ami.contrato.CodigoEvento c) {
        return switch (c) {
            case Normal -> CodigoEvento.NORMAL;
            case VoltageDip -> CodigoEvento.VOLTAGE_DIP;
            case Overload -> CodigoEvento.OVERLOAD;
            case LastGasp -> CodigoEvento.LAST_GASP;
            case Tamper -> CodigoEvento.TAMPER;
        };
    }

    public static co.edu.icesi.ami.contrato.CodigoEvento aSlice(CodigoEvento c) {
        return switch (c) {
            case NORMAL -> co.edu.icesi.ami.contrato.CodigoEvento.Normal;
            case VOLTAGE_DIP -> co.edu.icesi.ami.contrato.CodigoEvento.VoltageDip;
            case OVERLOAD -> co.edu.icesi.ami.contrato.CodigoEvento.Overload;
            case LAST_GASP -> co.edu.icesi.ami.contrato.CodigoEvento.LastGasp;
            case TAMPER -> co.edu.icesi.ami.contrato.CodigoEvento.Tamper;
        };
    }

    public static boolean esCritico(Datagrama d) {
        return d.eventCode == co.edu.icesi.ami.contrato.CodigoEvento.LastGasp
                || d.eventCode == co.edu.icesi.ami.contrato.CodigoEvento.Tamper;
    }

    // ------------------------------------------------------------------ lectura

    public static Lectura aLectura(Datagrama d) {
        if (d.eventCode == null) {
            throw new IllegalArgumentException("event_code ausente");
        }
        return new Lectura(
                d.meterId == null ? "" : d.meterId.trim(),
                d.transformerId == null ? "" : d.transformerId.trim(),
                Instant.ofEpochMilli(d.timestampMs),
                d.voltageRms, d.activePower, d.cumulativeKwh, aDominio(d.eventCode));
    }

    // ------------------------------------------------------------------ estado

    public static co.edu.icesi.ami.contrato.EstadoTransformador aDto(EstadoTransformador e, String zona) {
        return new co.edu.icesi.ami.contrato.EstadoTransformador(e.transformerId(), e.circuitId(), zona,
                e.ultimoTimestamp() == null ? 0 : e.ultimoTimestamp().toEpochMilli(),
                e.ultimoVoltaje(), e.ultimaPotenciaKw(),
                aSlice(e.ultimoEvento() == null ? CodigoEvento.NORMAL : e.ultimoEvento()),
                e.lecturas(), e.alarmasAbiertas(), aSlice(e.estado()));
    }

    public static EstadoTransformador aDominio(co.edu.icesi.ami.contrato.EstadoTransformador d) {
        return new EstadoTransformador(d.transformerId, d.circuitId,
                d.ultimoTsMs == 0 ? null : Instant.ofEpochMilli(d.ultimoTsMs), d.ultimoVoltaje, d.ultimaPotenciaKw,
                d.ultimoTsMs == 0 ? null : aDominio(d.ultimoEvento), d.lecturas, d.alarmasAbiertas, aDominio(d.estado));
    }

    public static co.edu.icesi.ami.contrato.EstadoOperativo aSlice(EstadoOperativo e) {
        return switch (e) {
            case SIN_DATOS -> co.edu.icesi.ami.contrato.EstadoOperativo.SinDatos;
            case NORMAL -> co.edu.icesi.ami.contrato.EstadoOperativo.Normal;
            case ALERTA -> co.edu.icesi.ami.contrato.EstadoOperativo.Alerta;
            case CRITICO -> co.edu.icesi.ami.contrato.EstadoOperativo.Critico;
        };
    }

    public static EstadoOperativo aDominio(co.edu.icesi.ami.contrato.EstadoOperativo e) {
        return switch (e) {
            case SinDatos -> EstadoOperativo.SIN_DATOS;
            case Normal -> EstadoOperativo.NORMAL;
            case Alerta -> EstadoOperativo.ALERTA;
            case Critico -> EstadoOperativo.CRITICO;
        };
    }

    // ------------------------------------------------------------------ alarmas

    public static co.edu.icesi.ami.contrato.EstadoAlarma aSlice(EstadoAlarma e) {
        return switch (e) {
            case ABIERTA -> co.edu.icesi.ami.contrato.EstadoAlarma.Abierta;
            case ATENDIDA -> co.edu.icesi.ami.contrato.EstadoAlarma.Atendida;
            case NORMALIZADA -> co.edu.icesi.ami.contrato.EstadoAlarma.Normalizada;
        };
    }

    public static EstadoAlarma aDominio(co.edu.icesi.ami.contrato.EstadoAlarma e) {
        return switch (e) {
            case Abierta -> EstadoAlarma.ABIERTA;
            case Atendida -> EstadoAlarma.ATENDIDA;
            case Normalizada -> EstadoAlarma.NORMALIZADA;
        };
    }

    public static AlarmaDto aDto(Alarma a) {
        return new AlarmaDto(a.id(), a.meterId(), a.transformerId(), a.circuitId(), a.timestamp().toEpochMilli(),
                aSlice(a.evento()), aSlice(a.estado()), a.abiertaEn() == null ? 0 : a.abiertaEn().toEpochMilli(),
                a.cerradaEn() == null ? 0 : a.cerradaEn().toEpochMilli());
    }

    public static Alarma aDominio(AlarmaDto d) {
        return new Alarma(d.id, d.meterId, d.transformerId, d.circuitId, Instant.ofEpochMilli(d.tsMs),
                aDominio(d.evento), aDominio(d.estado), d.abiertaEnMs == 0 ? null : Instant.ofEpochMilli(d.abiertaEnMs),
                d.cerradaEnMs == 0 ? null : Instant.ofEpochMilli(d.cerradaEnMs));
    }

    // ------------------------------------------------------------------ topologia

    public static Topologia aDto(CatalogoTopologia c, List<Medidor> medidores) {
        List<CircuitoDto> cs = new ArrayList<>();
        for (Circuito x : c.circuitos()) {
            cs.add(new CircuitoDto(x.circuitId(), x.nombre(), x.subestacionId() == null ? "" : x.subestacionId(),
                    x.zona(), x.tensionKv()));
        }
        List<TransformadorDto> ts = new ArrayList<>();
        for (Transformador x : c.transformadores()) {
            ts.add(new TransformadorDto(x.transformerId(), x.circuitId(), x.macromedidorId(), x.capacidadKva(),
                    x.latitud(), x.longitud(), x.barrio() == null ? "" : x.barrio()));
        }
        List<MedidorDto> ms = new ArrayList<>();
        for (Medidor x : medidores) {
            ms.add(new MedidorDto(x.meterId(), x.transformerId(), x.tipoUsuario() == null ? "" : x.tipoUsuario(),
                    x.estrato() == null ? 0 : x.estrato(), x.latitud(), x.longitud(), x.esMacromedidor()));
        }
        return new Topologia(cs.toArray(new CircuitoDto[0]), ts.toArray(new TransformadorDto[0]),
                ms.toArray(new MedidorDto[0]));
    }

    public static CatalogoTopologia aCatalogo(Topologia t) {
        List<Circuito> cs = new ArrayList<>();
        for (CircuitoDto x : t.circuitos) {
            cs.add(new Circuito(x.circuitId, x.nombre, x.subestacionId, x.zona, x.tensionKv));
        }
        List<Transformador> ts = new ArrayList<>();
        for (TransformadorDto x : t.transformadores) {
            ts.add(new Transformador(x.transformerId, x.circuitId, x.macromedidorId, x.capacidadKva, x.latitud,
                    x.longitud, x.barrio));
        }
        List<Medidor> ms = new ArrayList<>();
        for (MedidorDto x : t.medidores) {
            ms.add(new Medidor(x.meterId, x.transformerId, x.tipoUsuario, x.estrato == 0 ? null : x.estrato,
                    x.latitud, x.longitud, x.esMacromedidor));
        }
        return new CatalogoTopologia(cs, ts, ms);
    }

    // ------------------------------------------------------------------ balance

    public static FilaBalance aFila(BalanceMensual b) {
        return new FilaBalance("TRANSFORMADOR", b.anio(), b.mes(), b.transformerId(), b.circuitId(),
                b.energiaInyectadaKwh(), b.energiaRegistradaKwh(), b.perdidasKwh(), b.porcentajePerdidas(),
                b.alarmasTamper(), 1, b.clasificacion() == Clasificacion.CRITICO ? 1 : 0,
                b.clasificacion() == Clasificacion.CRITICO);
    }

    public static FilaBalance aFila(BalanceCircuito b) {
        return new FilaBalance("CIRCUITO", b.anio(), b.mes(), "", b.circuitId(), b.energiaInyectadaKwh(),
                b.energiaRegistradaKwh(), b.perdidasKwh(), b.porcentajePerdidas(), 0, b.transformadores(),
                b.transformadoresCriticos(), b.clasificacion() == Clasificacion.CRITICO);
    }

    public static BalanceMensual aBalance(FilaBalance f) {
        return new BalanceMensual(f.anio, f.mes, f.idTransformador, f.circuitId, f.inyectadaKwh, f.registradaKwh,
                f.alarmasTamper, f.critico ? Clasificacion.CRITICO : Clasificacion.NORMAL);
    }

    public static BalanceCircuito aBalanceCircuito(FilaBalance f) {
        return new BalanceCircuito(f.anio, f.mes, f.circuitId, f.inyectadaKwh, f.registradaKwh, f.transformadores,
                f.transformadoresCriticos, f.critico ? Clasificacion.CRITICO : Clasificacion.NORMAL);
    }
}
