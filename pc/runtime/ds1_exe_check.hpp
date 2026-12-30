#pragma once

#include <string>

namespace ds1 {

// Confere se o DARKSOULS.exe e o que foi recompilado, antes de reservar memoria e entrar no jogo. Devolve "" se serve, ou
// o codigo da causa, que a PcGameActivity traduz:
//   exe_missing    nao abriu o arquivo
//   exe_not_pe     nao e um executavel de Windows de 32 bits (cortado, arquivo errado)
//   exe_drm        o EntryPoint esta no involucro da Steam (.bind)
//   exe_version    outra versao do jogo: EntryPoint ou mapa das secoes diferente
// detail recebe os dados do arquivo para o log. Hash de secao diferente com o mesmo mapa NAO reprova: ha EXE com
// traducao ou remendo que funciona, porque o codigo que roda e o recompilado.
std::string check_exe(const std::string& path, std::string& detail);

} // namespace ds1
