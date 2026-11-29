package co.edu.icesi.ami.distribuida.worker;

import co.edu.icesi.ami.contrato.IDataReaderPrx;
import co.edu.icesi.ami.contrato.LecturaFallida;
import co.edu.icesi.ami.contrato.LoteLecturas;
import com.zeroc.Ice.LocalException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Componente LectorDataSet del nodo 6 (IPartitionLoader). Lee el historico del RepositorioAMI del nodo 3 a traves de
 * IDataReader (Ice TCP): abre un cursor sobre la particion (un mes, filtrada por medidores) y recibe lotes en
 * columnas. El Worker no tiene acceso a PostgreSQL: el unico camino al dato es la interfaz del nodo 3.
 */
public final class LectorDataSet implements IPartitionLoader {

    private final IDataReaderPrx remoto;
    private final int tamanoLote;

    public LectorDataSet(IDataReaderPrx remoto, int tamanoLote) {
        this.remoto = remoto;
        this.tamanoLote = Math.max(1, tamanoLote);
    }

    /** Version de la carga del historico en el nodo 3 (para saber si la copia columnar local sigue vigente). */
    public long versionHistorico() {
        return remoto.versionHistorico();
    }

    @Override
    public long leerParticion(int anio, int mes, Collection<String> medidores, ReceptorFilas receptor)
            throws IOException {
        String[] pedidos = medidores == null ? new String[0] : medidores.toArray(new String[0]);
        long cursor;
        try {
            cursor = remoto.abrirParticion(anio, mes, pedidos);
        } catch (LecturaFallida e) {
            throw new IOException("IDataReader no abrio " + anio + "-" + mes + ": " + e.motivo, e);
        } catch (LocalException e) {
            throw new IOException("IDataReader no responde: " + e, e);
        }
        List<String> diccionario = new ArrayList<>();
        long filas = 0;
        try {
            while (true) {
                LoteLecturas lote = remoto.siguienteLote(cursor, tamanoLote);
                for (String nuevo : lote.medidoresNuevos) {
                    diccionario.add(nuevo);
                }
                for (int i = 0; i < lote.medidor.length; i++) {
                    receptor.fila(diccionario.get(lote.medidor[i]), lote.energiaKwh[i], lote.codigo[i]);
                }
                filas += lote.medidor.length;
                if (lote.fin) {
                    break;
                }
            }
        } catch (LecturaFallida e) {
            throw new IOException("IDataReader fallo en " + anio + "-" + mes + ": " + e.motivo, e);
        } catch (LocalException e) {
            throw new IOException("IDataReader se interrumpio en " + anio + "-" + mes + ": " + e, e);
        } finally {
            try {
                remoto.cerrarParticion(cursor);
            } catch (LocalException ignorada) {
                // el nodo 3 vence los cursores abandonados
            }
        }
        return filas;
    }
}
