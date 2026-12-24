self:
{ config, lib, pkgs, ... }:
let
  cfg = config.services.youtuberss;
in {
  options.services.youtuberss = {
    enable = lib.mkEnableOption "YouTubeRSS podcast feeds";
    package = lib.mkOption {
      type = lib.types.package;
      default = self.packages.${pkgs.stdenv.hostPlatform.system}.default;
      description = "YouTubeRSS package to run.";
    };
    port = lib.mkOption {
      type = lib.types.port;
      default = 8080;
      description = "Loopback port for Gunicorn.";
    };
    configFile = lib.mkOption {
      type = lib.types.str;
      description = "Absolute runtime path to the private JSON config, outside the Nix store.";
    };
  };

  config = lib.mkIf cfg.enable {
    systemd.services.youtuberss = {
      description = "YouTubeRSS podcast feeds";
      wantedBy = [ "multi-user.target" ];
      after = [ "network.target" ];
      environment = {
        YOUTUBERSS_BIND = "127.0.0.1:${toString cfg.port}";
        YOUTUBERSS_TIMEOUT = "600";
        HOME = "/var/lib/youtuberss";
      };
      serviceConfig = {
        ExecStart = "${cfg.package}/bin/youtuberss";
        LoadCredential = "conf.json:${cfg.configFile}";
        Environment = "YOUTUBERSS_CONFIG=%d/conf.json";
        DynamicUser = true;
        StateDirectory = "youtuberss";
        WorkingDirectory = "/var/lib/youtuberss";
        Restart = "on-failure";
        PrivateTmp = true;
        NoNewPrivileges = true;
        ProtectHome = true;
        ProtectSystem = "strict";
      };
    };
  };
}
