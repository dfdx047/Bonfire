#pragma once

#include <cstddef>
#include <cstdint>
#include <string>

namespace ds1::save_guard {

// Um .sl2 do Dark Souls 1: container BND4 em que cada bloco comeca com o MD5 do proprio conteudo. Falso se faltar um
// pedaco ou se algum bloco nao bater, que e como fica um arquivo cuja gravacao foi interrompida.
bool is_valid_sl2(const uint8_t* data, size_t size);

// Chamado quando o jogo fecha um .sl2 aberto para escrita. Em outra thread, confere o arquivo e guarda em copies_dir:
//   <nome>.ultimo      a ultima gravacao inteira
//   <nome>.1 ... .5    historico, no maximo uma copia a cada 5 minutos (.1 e a mais nova)
void on_save_written(const std::string& path, const std::string& copies_dir);

// Antes de abrir o jogo: se o save existe e esta cortado, e a ultima copia esta inteira, volta a copia. O arquivo ruim
// fica em copies_dir. Save apagado pelo usuario nao volta. Devolve true quando trocou.
bool restore_if_broken(const std::string& path, const std::string& copies_dir);

// Espera a fila esvaziar (saida do jogo e testes).
void flush();

std::string md5_hex(const uint8_t* data, size_t size);

} // namespace ds1::save_guard
