package com.example.reportservice.support;

import com.example.reportservice.auth.Access;
import com.example.reportservice.auth.Authenticator;
import com.example.reportservice.auth.User;
import java.util.Set;

/** Users for the tests, and logins that let them in. */
public final class Logins {

  /** A super user, who may use every realm, with both roles of the service. */
  public static final User ADMIN =
      new User(
          "master", "admin", true, Set.of(Access.READ.role(), Access.WRITE.role()), "admin-token");

  /** A user of the realm smartcity with both roles of the service. */
  public static final User CITY_WRITER =
      new User(
          "smartcity",
          "writer",
          false,
          Set.of(Access.READ.role(), Access.WRITE.role()),
          "writer-token");

  /** A user of the realm smartcity who may only read. */
  public static final User CITY_READER =
      new User("smartcity", "reader", false, Set.of(Access.READ.role()), "reader-token");

  private Logins() {}

  /** Lets every request in as the user, whatever its {@code Authorization} header says. */
  public static Authenticator as(User user) {
    return authorization -> user;
  }
}
